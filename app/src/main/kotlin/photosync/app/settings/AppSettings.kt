package photosync.app.settings

import photosync.app.media.CAMERA_FOLDER
import photosync.core.SyncSettings

/**
 * Все настройки приложения.
 *
 * Токен Pi здесь не хранится: он живёт в [SettingsStore] зашифрованным, здесь — только
 * адрес Pi и запомненный archive-id.
 */
data class AppSettings(
    val target: SyncSettings.Target = SyncSettings.Target.AUTO,
    val driveAfterDays: Int = 1,
    val folders: Set<String> = setOf(CAMERA_FOLDER),
    val knownFolders: Set<String>? = null,
    val startFromMillis: Long? = null,
    val requireCharging: Boolean = false,
    val piUrl: String? = null,
    val archiveId: String? = null,
    val driveEnabled: Boolean = false,
    val driveNeedsSignIn: Boolean = false,
    val debugLog: Boolean = false,
) {
    /** Домашний Pi настроен: известны и адрес, и archive-id. */
    val isPiConfigured: Boolean
        get() = piUrl != null && archiveId != null

    /** Настройки прохода синхронизации; null, пока не выбрана дата начала. */
    fun toSyncSettings(): SyncSettings? {
        val start = startFromMillis ?: return null
        return SyncSettings(target, driveAfterDays, folders, start)
    }
}
