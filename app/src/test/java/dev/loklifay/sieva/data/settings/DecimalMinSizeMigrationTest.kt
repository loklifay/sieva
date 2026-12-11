package dev.loklifay.sieva.data.settings

import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import dev.loklifay.sieva.engine.model.ScanSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class DecimalMinSizeMigrationTest {

    private val minSize = longPreferencesKey("min_file_size_bytes")
    private val decimal = booleanPreferencesKey("min_file_size_decimal")

    @TempDir
    lateinit var directory: File

    @Test
    fun `whole binary units keep the number the wheels showed`() {
        assertEquals(0L, decimalMinSizeBytes(0))
        assertEquals(1_000L, decimalMinSizeBytes(1_024))
        assertEquals(300_000L, decimalMinSizeBytes(300L * 1_024))
        assertEquals(1_000_000L, decimalMinSizeBytes(1_048_576))
        assertEquals(2_000_000L, decimalMinSizeBytes(2_048L * 1_024))
        assertEquals(1_500_000L, decimalMinSizeBytes(1_500L * 1_024))
    }

    @Test
    fun `a value that is no whole binary unit keeps its bytes`() {
        assertEquals(1_000L, decimalMinSizeBytes(1_000))
        assertEquals(1_500L, decimalMinSizeBytes(1_500))
    }

    @Test
    fun `the migration converts once and marks the store`() = runTest {
        val migrated = SettingsRepository.DecimalMinSizeMigration.migrate(preferencesOf(minSize to 1_048_576L))

        assertEquals(1_000_000L, migrated[minSize])
        assertEquals(true, migrated[decimal])
        assertFalse(SettingsRepository.DecimalMinSizeMigration.shouldMigrate(migrated))
    }

    @Test
    fun `a store without a saved size is only marked`() = runTest {
        val empty = emptyPreferences()
        assertTrue(SettingsRepository.DecimalMinSizeMigration.shouldMigrate(empty))

        val migrated = SettingsRepository.DecimalMinSizeMigration.migrate(empty)

        assertEquals(null, migrated[minSize])
        assertEquals(true, migrated[decimal])
    }

    @Test
    fun `a 1 MB saved before the update reads as 1 MB`() = runTest {
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val store = PreferenceDataStoreFactory.create(
            migrations = listOf(savedBeforeUpdate, SettingsRepository.DecimalMinSizeMigration),
            scope = scope,
        ) { File(directory, "settings.preferences_pb") }

        assertEquals(1_000_000L, SettingsRepository(store).scanSettings.first().minFileSizeBytes)
        scope.cancel()
    }

    @Test
    fun `a size saved after the update is not migrated again`() = runTest {
        val store = InMemoryStore()
        // 1024 KB is also a whole binary unit, so a second migration would change it.
        SettingsRepository(store).save(ScanSettings(minFileSizeBytes = 1_024_000L))

        assertFalse(SettingsRepository.DecimalMinSizeMigration.shouldMigrate(store.data.first()))
    }

    private class InMemoryStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
    }

    /** Puts a 1 MB minimum saved in binary units into an empty store. */
    private val savedBeforeUpdate = object : DataMigration<Preferences> {
        override suspend fun shouldMigrate(currentData: Preferences) = currentData.asMap().isEmpty()

        override suspend fun migrate(currentData: Preferences): Preferences = preferencesOf(minSize to 1_048_576L)

        override suspend fun cleanUp() = Unit
    }
}
