package dev.loklifay.sieva.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.loklifay.sieva.engine.model.AlbumSelection
import dev.loklifay.sieva.engine.model.HashMethod
import dev.loklifay.sieva.engine.model.ScanSettings
import dev.loklifay.sieva.util.SievaLog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import kotlin.enums.enumEntries

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    corruptionHandler = ReplaceFileCorruptionHandler { error ->
        SievaLog.e("Settings file is corrupt, starting from defaults", error)
        emptyPreferences()
    },
)

/** The last scan settings, remembered between runs. Small and device-local. */
class SettingsRepository(private val context: Context) {
    private object Keys {
        val METHOD = stringPreferencesKey("scan_method")
        val THRESHOLD = intPreferencesKey("similarity_threshold")
        val MIN_SIZE_BYTES = longPreferencesKey("min_file_size_bytes")

        /** Preset name from before sizes were free-form. Read as a fallback, removed on save. */
        val LEGACY_MIN_SIZE = stringPreferencesKey("min_file_size")
        val ALBUM_MODE = stringPreferencesKey("album_mode")
        val ALBUM_BUCKETS = stringSetPreferencesKey("album_buckets")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val CACHE_ENABLED = booleanPreferencesKey("hash_cache_enabled")
        val COLOR_GATE = booleanPreferencesKey("experiment_color_gate")
    }

    /** The stored preferences. A read failure yields defaults. */
    private val data: Flow<Preferences> = context.dataStore.data.catch { error ->
        if (error !is IOException) throw error
        SievaLog.e("Settings could not be read, using defaults", error)
        emit(emptyPreferences())
    }

    private suspend fun write(transform: (MutablePreferences) -> Unit) {
        try {
            context.dataStore.edit(transform)
        } catch (error: IOException) {
            SievaLog.e("Settings could not be saved", error)
        }
    }

    val themeMode: Flow<ThemeMode> = data.map { prefs ->
        enumOrDefault(prefs[Keys.THEME_MODE], ThemeMode.SYSTEM)
    }

    suspend fun saveThemeMode(mode: ThemeMode) {
        write { prefs -> prefs[Keys.THEME_MODE] = mode.name }
    }

    /** Whether hashes are cached between scans. Off means nothing is written to disk. */
    val cacheEnabled: Flow<Boolean> = data.map { prefs -> prefs[Keys.CACHE_ENABLED] ?: true }

    suspend fun saveCacheEnabled(enabled: Boolean) {
        write { prefs -> prefs[Keys.CACHE_ENABLED] = enabled }
    }

    /** Experimental colour-histogram gate on the SIMILAR tier. Off by default. */
    val colorGateEnabled: Flow<Boolean> = data.map { prefs -> prefs[Keys.COLOR_GATE] ?: false }

    suspend fun saveColorGateEnabled(enabled: Boolean) {
        write { prefs -> prefs[Keys.COLOR_GATE] = enabled }
    }

    val scanSettings: Flow<ScanSettings> = data.map { prefs ->
        ScanSettings(
            method = enumOrDefault(prefs[Keys.METHOD], HashMethod.BOTH),
            similarityThreshold = (prefs[Keys.THRESHOLD] ?: ScanSettings.DEFAULT_THRESHOLD)
                .coerceIn(ScanSettings.MIN_THRESHOLD, ScanSettings.MAX_THRESHOLD),
            minFileSizeBytes = prefs[Keys.MIN_SIZE_BYTES]?.coerceAtLeast(0)
                ?: prefs[Keys.LEGACY_MIN_SIZE]?.let(::legacyMinSizeBytes)
                ?: ScanSettings.DEFAULT_MIN_FILE_SIZE_BYTES,
            albums = AlbumSelection(
                mode = enumOrDefault(prefs[Keys.ALBUM_MODE], AlbumSelection.Mode.ALL),
                buckets = prefs[Keys.ALBUM_BUCKETS].orEmpty(),
            ),
        )
    }

    suspend fun save(settings: ScanSettings) {
        write { prefs ->
            prefs[Keys.METHOD] = settings.method.name
            prefs[Keys.THRESHOLD] = settings.similarityThreshold
            prefs[Keys.MIN_SIZE_BYTES] = settings.minFileSizeBytes
            prefs.remove(Keys.LEGACY_MIN_SIZE)
            prefs[Keys.ALBUM_MODE] = settings.albums.mode.name
            prefs[Keys.ALBUM_BUCKETS] = settings.albums.buckets
        }
    }
}

/** The entry of [E] named [name], or [default] for a missing or unknown name. */
internal inline fun <reified E : Enum<E>> enumOrDefault(name: String?, default: E): E =
    enumEntries<E>().firstOrNull { it.name == name } ?: default

/** The byte size of a legacy preset name, or null for an unknown name. */
@Suppress("MagicNumber") // The old preset table, verbatim.
internal fun legacyMinSizeBytes(name: String): Long? = when (name) {
    "ANY" -> 0L
    "KB1" -> 1L * KIB
    "KB10" -> 10L * KIB
    "KB50" -> 50L * KIB
    "KB100" -> 100L * KIB
    "KB500" -> 500L * KIB
    "MB1" -> 1L * MIB
    "MB2" -> 2L * MIB
    "MB5" -> 5L * MIB
    else -> null
}

private const val KIB = 1_024L
private const val MIB = KIB * KIB
