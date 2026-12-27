package dev.loklifay.sieva.data.settings

import android.content.Context
import androidx.datastore.core.DataMigration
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
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.engine.model.ScanSettings
import dev.loklifay.sieva.util.SievaLog
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import java.io.IOException
import kotlin.enums.enumEntries

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    corruptionHandler = ReplaceFileCorruptionHandler { error ->
        SievaLog.e("Settings file is corrupt, starting from defaults", error)
        emptyPreferences()
    },
    produceMigrations = { listOf(SettingsRepository.DecimalMinSizeMigration) },
)

/** The last scan settings, remembered between runs. Small and device-local. */
class SettingsRepository internal constructor(private val dataStore: DataStore<Preferences>) {
    constructor(context: Context) : this(context.dataStore)

    private object Keys {
        val METHOD = stringPreferencesKey("scan_method")
        val THRESHOLD = intPreferencesKey("similarity_threshold")
        val MIN_SIZE_BYTES = longPreferencesKey("min_file_size_bytes")

        /** Set once [MIN_SIZE_BYTES] holds decimal units. */
        val MIN_SIZE_DECIMAL = booleanPreferencesKey("min_file_size_decimal")

        /** Preset name from before sizes were free-form. Read as a fallback, removed on save. */
        val LEGACY_MIN_SIZE = stringPreferencesKey("min_file_size")
        val ALBUM_MODE = stringPreferencesKey("album_mode")
        val ALBUM_BUCKETS = stringSetPreferencesKey("album_buckets")
        val MEDIA_KINDS = stringSetPreferencesKey("media_kinds")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val CACHE_ENABLED = booleanPreferencesKey("hash_cache_enabled")
        val COLOR_GATE = booleanPreferencesKey("experiment_color_gate")
        val LOCATION_WARNING = booleanPreferencesKey("location_warning")
        val UPDATE_AUTO_CHECK = booleanPreferencesKey("update_auto_check")
        val UPDATE_LAST_CHECK = longPreferencesKey("update_last_check")
        val UPDATE_FOUND = stringPreferencesKey("update_found")
    }

    /** The stored preferences. A read failure yields defaults. */
    private val data: Flow<Preferences> = dataStore.data.catch { error ->
        if (error !is IOException) throw error
        SievaLog.e("Settings could not be read, using defaults", error)
        emit(emptyPreferences())
    }

    /** For settings whose default must not replace an unread value. Retries a failed read. */
    private val storedData: Flow<Preferences> = dataStore.data.retryWhen { error, attempt ->
        if (error !is IOException) return@retryWhen false
        SievaLog.e("Settings could not be read, retrying", error)
        delay(minOf(RETRY_BASE_MS shl attempt.coerceAtMost(RETRY_MAX_SHIFT).toInt(), RETRY_MAX_MS))
        true
    }

    private suspend fun write(transform: (MutablePreferences) -> Unit) {
        try {
            dataStore.edit(transform)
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

    /** Off means nothing is written to disk. */
    val cacheEnabled: Flow<Boolean> = storedData.map { prefs -> prefs[Keys.CACHE_ENABLED] ?: true }

    suspend fun saveCacheEnabled(enabled: Boolean) {
        write { prefs -> prefs[Keys.CACHE_ENABLED] = enabled }
    }

    /** Experimental colour-histogram gate on the SIMILAR tier. Off by default. */
    val colorGateEnabled: Flow<Boolean> = data.map { prefs -> prefs[Keys.COLOR_GATE] ?: false }

    suspend fun saveColorGateEnabled(enabled: Boolean) {
        write { prefs -> prefs[Keys.COLOR_GATE] = enabled }
    }

    /** Warns before permanently deleting copies whose location could not be compared. */
    val locationWarningEnabled: Flow<Boolean> = storedData.map { prefs -> prefs[Keys.LOCATION_WARNING] ?: false }

    suspend fun saveLocationWarningEnabled(enabled: Boolean) {
        write { prefs -> prefs[Keys.LOCATION_WARNING] = enabled }
    }

    val updateAutoCheck: Flow<Boolean> = storedData.map { prefs -> prefs[Keys.UPDATE_AUTO_CHECK] ?: false }

    suspend fun saveUpdateAutoCheck(enabled: Boolean) {
        write { prefs -> prefs[Keys.UPDATE_AUTO_CHECK] = enabled }
    }

    val updateLastCheckMs: Flow<Long?> = data.map { prefs -> prefs[Keys.UPDATE_LAST_CHECK] }

    /** An `AppRelease` as JSON. */
    val foundUpdate: Flow<String?> = data.map { prefs -> prefs[Keys.UPDATE_FOUND] }

    suspend fun saveUpdateCheck(timeMs: Long, found: String?) {
        write { prefs ->
            prefs[Keys.UPDATE_LAST_CHECK] = timeMs
            if (found != null) prefs[Keys.UPDATE_FOUND] = found else prefs.remove(Keys.UPDATE_FOUND)
        }
    }

    /** The scan form saves these as a whole, so defaults shown for an unread value would overwrite it. */
    val scanSettings: Flow<ScanSettings> = storedData.map { prefs ->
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
            kinds = MediaKind.entries.filterTo(LinkedHashSet()) { it.name in prefs[Keys.MEDIA_KINDS].orEmpty() }
                .ifEmpty { setOf(MediaKind.PHOTO) },
        )
    }

    suspend fun save(settings: ScanSettings) {
        write { prefs ->
            prefs[Keys.METHOD] = settings.method.name
            prefs[Keys.THRESHOLD] = settings.similarityThreshold
            prefs[Keys.MIN_SIZE_BYTES] = settings.minFileSizeBytes
            prefs[Keys.MIN_SIZE_DECIMAL] = true
            prefs.remove(Keys.LEGACY_MIN_SIZE)
            prefs[Keys.ALBUM_MODE] = settings.albums.mode.name
            prefs[Keys.ALBUM_BUCKETS] = settings.albums.buckets
            prefs[Keys.MEDIA_KINDS] = settings.kinds.mapTo(HashSet()) { it.name }
        }
    }

    /** Moves [Keys.MIN_SIZE_BYTES] from binary to decimal units, once. */
    internal object DecimalMinSizeMigration : DataMigration<Preferences> {
        override suspend fun shouldMigrate(currentData: Preferences): Boolean =
            currentData[Keys.MIN_SIZE_DECIMAL] != true

        override suspend fun migrate(currentData: Preferences): Preferences =
            currentData.toMutablePreferences().apply {
                this[Keys.MIN_SIZE_BYTES]?.let { this[Keys.MIN_SIZE_BYTES] = decimalMinSizeBytes(it) }
                this[Keys.MIN_SIZE_DECIMAL] = true
            }

        override suspend fun cleanUp() = Unit
    }
}

/** The entry of [E] named [name], or [default] for a missing or unknown name. */
internal inline fun <reified E : Enum<E>> enumOrDefault(name: String?, default: E): E =
    enumEntries<E>().firstOrNull { it.name == name } ?: default

/** The byte size of a legacy preset name in decimal units, or null for an unknown name. */
@Suppress("MagicNumber") // The old preset table, in decimal units.
internal fun legacyMinSizeBytes(name: String): Long? = when (name) {
    "ANY" -> 0L
    "KB1" -> 1L * KB
    "KB10" -> 10L * KB
    "KB50" -> 50L * KB
    "KB100" -> 100L * KB
    "KB500" -> 500L * KB
    "MB1" -> 1L * MB
    "MB2" -> 2L * MB
    "MB5" -> 5L * MB
    else -> null
}

/** Rewrites a minimum size stored in binary units so it reads the same in decimal ones: 1 MiB becomes 1 MB. */
internal fun decimalMinSizeBytes(binaryBytes: Long): Long = when {
    binaryBytes > 0 && binaryBytes % MIB == 0L -> binaryBytes / MIB * MB
    binaryBytes > 0 && binaryBytes % KIB == 0L -> binaryBytes / KIB * KB
    // The picker never wrote such a value, so there is no unit to keep and the bytes stay.
    else -> binaryBytes
}

private const val RETRY_BASE_MS = 500L
private const val RETRY_MAX_MS = 30_000L
private const val RETRY_MAX_SHIFT = 6L

private const val KB = 1_000L
private const val MB = KB * KB
private const val KIB = 1_024L
private const val MIB = KIB * KIB
