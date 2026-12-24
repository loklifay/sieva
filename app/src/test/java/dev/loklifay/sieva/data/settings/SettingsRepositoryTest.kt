package dev.loklifay.sieva.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import app.cash.turbine.test
import dev.loklifay.sieva.engine.model.AlbumSelection
import dev.loklifay.sieva.engine.model.HashMethod
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.engine.model.ScanSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.IOException

class SettingsRepositoryTest {

    /** Fails the next [failures] reads with an [IOException]. */
    private class FlakyStore : DataStore<Preferences> {
        var failures = 0
        private val state = MutableStateFlow(emptyPreferences())

        override val data: Flow<Preferences> = flow {
            if (failures > 0) {
                failures--
                throw IOException("read failed")
            }
            emitAll(state)
        }

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
    }

    @Test
    fun `a failed read of the cache setting is retried, never replaced by the default`() = runTest {
        val store = FlakyStore()
        val repository = SettingsRepository(store)
        repository.saveCacheEnabled(false)
        store.failures = 3

        repository.cacheEnabled.test {
            assertEquals(false, awaitItem())
            assertEquals(0, store.failures)
        }
    }

    @Test
    fun `scan settings survive a failed read and an edit after it`() = runTest {
        val store = FlakyStore()
        val repository = SettingsRepository(store)
        val stored = ScanSettings(
            method = HashMethod.EXACT,
            albums = AlbumSelection(AlbumSelection.Mode.EXCLUDE, setOf("Camera")),
            kinds = setOf(MediaKind.VIDEO),
        )
        repository.save(stored)
        store.failures = 2

        val read = repository.scanSettings.first()
        assertEquals(stored, read)

        val edited = read.copy(similarityThreshold = ScanSettings.MIN_THRESHOLD)
        repository.save(edited)
        assertEquals(edited, repository.scanSettings.first())
    }

    @Test
    fun `the location warning is off until switched on`() = runTest {
        val repository = SettingsRepository(FlakyStore())
        assertEquals(false, repository.locationWarningEnabled.first())
        repository.saveLocationWarningEnabled(true)
        assertEquals(true, repository.locationWarningEnabled.first())
    }

    @Test
    fun `chosen kinds are remembered and photos are the default`() = runTest {
        val repository = SettingsRepository(FlakyStore())
        assertEquals(setOf(MediaKind.PHOTO), repository.scanSettings.first().kinds)

        val chosen = setOf(MediaKind.VIDEO, MediaKind.AUDIO)
        repository.save(ScanSettings(kinds = chosen))
        assertEquals(chosen, repository.scanSettings.first().kinds)
    }

    @Test
    fun `the cache setting keeps following writes after a failed read`() = runTest {
        val store = FlakyStore()
        val repository = SettingsRepository(store)
        repository.saveCacheEnabled(false)
        store.failures = 1

        repository.cacheEnabled.test {
            assertEquals(false, awaitItem())
            repository.saveCacheEnabled(true)
            assertEquals(true, awaitItem())
            repository.saveCacheEnabled(false)
            assertEquals(false, awaitItem())
        }
    }
}
