package dev.loklifay.sieva.update

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import dev.loklifay.sieva.data.settings.SettingsRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class AppUpdatesTest {
    @TempDir
    lateinit var cacheDir: File

    private var now = TimeUnit.DAYS.toMillis(20_000)
    private val settings = SettingsRepository(InMemoryDataStore())
    private val installer = mockk<UpdateInstaller>()
    private val server = FakeServer()
    private val busy = MutableStateFlow(false)

    @BeforeEach
    fun setUp() {
        every { installer.isAllowed } returns true
        coEvery { installer.install(any()) } returns Unit
    }

    @Test
    fun `nothing goes online until the daily check is switched on`() = runTest {
        val updates = updates()
        updates.onStart()
        runCurrent()
        assertEquals(0, server.checks)

        updates.setAutoCheck(true)
        runCurrent()
        assertEquals(1, server.checks)
        assertEquals("9999.1.2", updates.state.value.release?.versionName)
    }

    @Test
    fun `a manual check works with the daily one off`() = runTest {
        val updates = updates()
        updates.check()
        runCurrent()

        assertEquals("9999.1.2", updates.state.value.release?.versionName)
    }

    @Test
    fun `the daily check waits a day after the last answer`() = runTest {
        settings.saveUpdateAutoCheck(true)
        val updates = updates()
        updates.startAgain(this)
        now += DAY_MS - 1
        updates.startAgain(this)
        assertEquals(1, server.checks)

        now += 1
        updates.startAgain(this)
        assertEquals(2, server.checks)
    }

    @Test
    fun `a failed check is retried after an hour, not on every return to the app`() = runTest {
        settings.saveUpdateAutoCheck(true)
        server.failure = IOException("offline")
        val updates = updates()
        repeat(2) { updates.startAgain(this) }
        assertEquals(1, server.checks)
        assertEquals(UpdateProblem.CHECK, updates.state.value.problem)

        now += TimeUnit.HOURS.toMillis(1)
        updates.startAgain(this)
        assertEquals(2, server.checks)
    }

    @Test
    fun `a copy from Google Play never checks`() = runTest {
        settings.saveUpdateAutoCheck(true)
        every { installer.isAllowed } returns false
        updates().startAgain(this)

        assertEquals(0, server.checks)
    }

    @Test
    fun `an older release leaves nothing to offer`() = runTest {
        server.tag = "v2020.1.1"
        val updates = updates()
        updates.check()
        runCurrent()

        assertNull(updates.state.value.release)
        assertTrue(updates.state.value.upToDate)
    }

    @Test
    fun `an answer of another shape is a failed check`() = runTest {
        server.answer = "<html>"
        val updates = updates()
        updates.check()
        runCurrent()

        assertEquals(UpdateProblem.CHECK, updates.state.value.problem)
        assertEquals(false, updates.state.value.checking)
    }

    @Test
    fun `a finished download opens the confirmation while the app is on screen`() = runTest {
        val updates = found()
        updates.onStart()
        updates.download()
        runCurrent()

        assertEquals(UpdateStage.Downloaded, updates.state.value.stage)
        coVerify(exactly = 1) { installer.install(match { it.readBytes().contentEquals(APK) }) }
    }

    @Test
    fun `a download that ends in the background waits for a tap`() = runTest {
        val updates = found()
        updates.onStart()
        updates.onStop()
        updates.download()
        runCurrent()
        coVerify(exactly = 0) { installer.install(any()) }

        updates.install()
        runCurrent()
        coVerify(exactly = 1) { installer.install(any()) }
    }

    @Test
    fun `nothing is installed during a scan or a deletion`() = runTest {
        busy.value = true
        val updates = found()
        updates.onStart()
        updates.download()
        updates.install()
        runCurrent()
        assertEquals(UpdateStage.Downloaded, updates.state.value.stage)
        coVerify(exactly = 0) { installer.install(any()) }

        busy.value = false
        updates.install()
        runCurrent()
        coVerify(exactly = 1) { installer.install(any()) }
    }

    @Test
    fun `an APK that does not match its digest is thrown away`() = runTest {
        server.sha256 = "0".repeat(64)
        val updates = found()
        updates.onStart()
        updates.download()
        runCurrent()

        assertEquals(UpdateStage.Available, updates.state.value.stage)
        assertEquals(UpdateProblem.DOWNLOAD, updates.state.value.problem)
        assertEquals(0, File(cacheDir, "updates").listFiles().orEmpty().size)
        coVerify(exactly = 0) { installer.install(any()) }
    }

    @Test
    fun `a cancelled download can start again`() = runTest {
        val updates = found()
        updates.download()
        updates.cancelDownload()
        runCurrent()
        assertEquals(UpdateStage.Available, updates.state.value.stage)

        updates.download()
        runCurrent()
        assertEquals(UpdateStage.Downloaded, updates.state.value.stage)
    }

    @Test
    fun `a downloaded update is offered after a restart without going online`() = runTest {
        val updates = found()
        updates.download()
        runCurrent()

        val restarted = updates()
        restarted.startAgain(this)

        assertEquals(1, server.checks)
        assertEquals(UpdateStage.Downloaded, restarted.state.value.stage)
    }

    private fun TestScope.found(): AppUpdates = updates().also {
        it.check()
        runCurrent()
    }

    private fun AppUpdates.startAgain(scope: TestScope) {
        onStart()
        scope.runCurrent()
    }

    private fun TestScope.updates(): AppUpdates {
        val io = StandardTestDispatcher(testScheduler)
        return AppUpdates(
            server, settings, UpdateDownloader(cacheDir, server, io), installer, busy, backgroundScope, io, { now },
        )
    }

    private class FakeServer : ReleaseServer {
        var tag = "v9999.1.2"
        var sha256 = APK_SHA256
        var answer: String? = null
        var failure: IOException? = null
        var checks = 0

        override fun latestRelease(): String {
            checks++
            failure?.let { throw it }
            return answer ?: """{"tag_name":"$tag","body":"### New","assets":[{"name":"sieva.apk",""" +
                """"size":${APK.size},"digest":"sha256:$sha256","browser_download_url":"https://github.com/a.apk"}]}"""
        }

        override fun openApk(url: String): InputStream = APK.inputStream()
    }

    private class InMemoryDataStore : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }

    private companion object {
        val DAY_MS = TimeUnit.DAYS.toMillis(1)
        val APK = ByteArray(100_000) { it.toByte() }
        val APK_SHA256 = MessageDigest.getInstance("SHA-256").digest(APK).toHexString()
    }
}
