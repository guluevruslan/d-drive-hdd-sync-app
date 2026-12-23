package photosync.app.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import photosync.app.media.CAMERA_FOLDER
import photosync.core.PiConfig
import photosync.core.SyncSettings

/** Единственный файл настроек приложения. */
val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

private const val MAX_DRIVE_AFTER_DAYS = 365

private val KEY_TARGET = stringPreferencesKey("target")
private val KEY_DRIVE_AFTER_DAYS = intPreferencesKey("driveAfterDays")
private val KEY_FOLDERS = stringSetPreferencesKey("folders")
private val KEY_KNOWN_FOLDERS = stringSetPreferencesKey("knownFolders")
private val KEY_START_FROM = longPreferencesKey("startFromMillis")
private val KEY_REQUIRE_CHARGING = booleanPreferencesKey("requireCharging")
private val KEY_PI_URL = stringPreferencesKey("piUrl")
private val KEY_ARCHIVE_ID = stringPreferencesKey("archiveId")
private val KEY_TOKEN = stringPreferencesKey("token")
private val KEY_DRIVE_ENABLED = booleanPreferencesKey("driveEnabled")
private val KEY_DRIVE_NEEDS_SIGN_IN = booleanPreferencesKey("driveNeedsSignIn")
private val KEY_DEBUG_LOG = booleanPreferencesKey("debugLog")

/**
 * Хранение настроек в DataStore. Обычные поля лежат открыто, токен Pi — только
 * шифротекстом через [TokenCipher]: в toString, журнал и исключения он не попадает.
 */
class SettingsStore(
    private val dataStore: DataStore<Preferences>,
    private val cipher: TokenCipher,
    private val clock: Clock = Clock.systemUTC(),
) {
    val settings: Flow<AppSettings> = dataStore.data.map { it.toAppSettings() }

    /**
     * Атомарно применяет [transform]. Адрес Pi, archive-id и токен этим методом не
     * меняются; driveAfterDays приводится к 0..365.
     */
    suspend fun update(transform: (AppSettings) -> AppSettings) {
        dataStore.edit { prefs ->
            val next = transform(prefs.toAppSettings())
            prefs[KEY_TARGET] = next.target.name
            prefs[KEY_DRIVE_AFTER_DAYS] = next.driveAfterDays.coerceIn(0, MAX_DRIVE_AFTER_DAYS)
            prefs[KEY_FOLDERS] = next.folders
            if (next.knownFolders == null) {
                prefs.remove(KEY_KNOWN_FOLDERS)
            } else {
                prefs[KEY_KNOWN_FOLDERS] = next.knownFolders
            }
            if (next.startFromMillis == null) {
                prefs.remove(KEY_START_FROM)
            } else {
                prefs[KEY_START_FROM] = next.startFromMillis
            }
            prefs[KEY_REQUIRE_CHARGING] = next.requireCharging
            prefs[KEY_DRIVE_ENABLED] = next.driveEnabled
            prefs[KEY_DRIVE_NEEDS_SIGN_IN] = next.driveNeedsSignIn
            prefs[KEY_DEBUG_LOG] = next.debugLog
            // piUrl, archiveId и токен не записываются — остаются как есть.
        }
    }

    /**
     * Одной операцией записывает адрес, archive-id и зашифрованный токен. Дату начала
     * ставит, только если её ещё нет: по умолчанию синхронизируются только новые файлы.
     */
    suspend fun savePi(config: PiConfig) {
        val encryptedToken = cipher.encrypt(config.token)
        dataStore.edit { prefs ->
            prefs[KEY_PI_URL] = config.baseUrl.toString()
            prefs[KEY_ARCHIVE_ID] = config.archiveId
            prefs[KEY_TOKEN] = encryptedToken
            if (prefs[KEY_START_FROM] == null) {
                prefs[KEY_START_FROM] = clock.millis()
            }
        }
    }

    /** Настройки подключения; null, если Pi не настроен или токен не расшифрован. */
    suspend fun piConfig(): PiConfig? {
        val prefs = dataStore.data.first()
        val baseUrl = prefs[KEY_PI_URL]?.toHttpUrlOrNull() ?: return null
        val archiveId = prefs[KEY_ARCHIVE_ID] ?: return null
        val token = prefs[KEY_TOKEN]?.let { cipher.decrypt(it) } ?: return null
        return PiConfig(baseUrl, token, archiveId)
    }

    /** Забывает Pi: адрес, archive-id и шифротокен. Остальные настройки остаются. */
    suspend fun forgetPi() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_PI_URL)
            prefs.remove(KEY_ARCHIVE_ID)
            prefs.remove(KEY_TOKEN)
        }
    }
}

/** Неизвестное значение target в хранилище читается как AUTO. */
private fun Preferences.toAppSettings(): AppSettings = AppSettings(
    target = when (this[KEY_TARGET]) {
        SyncSettings.Target.PI_ONLY.name -> SyncSettings.Target.PI_ONLY
        SyncSettings.Target.DRIVE_ONLY.name -> SyncSettings.Target.DRIVE_ONLY
        else -> SyncSettings.Target.AUTO
    },
    driveAfterDays = this[KEY_DRIVE_AFTER_DAYS] ?: 1,
    folders = this[KEY_FOLDERS] ?: setOf(CAMERA_FOLDER),
    knownFolders = this[KEY_KNOWN_FOLDERS],
    startFromMillis = this[KEY_START_FROM],
    requireCharging = this[KEY_REQUIRE_CHARGING] ?: false,
    piUrl = this[KEY_PI_URL],
    archiveId = this[KEY_ARCHIVE_ID],
    driveEnabled = this[KEY_DRIVE_ENABLED] ?: false,
    driveNeedsSignIn = this[KEY_DRIVE_NEEDS_SIGN_IN] ?: false,
    debugLog = this[KEY_DEBUG_LOG] ?: false,
)
