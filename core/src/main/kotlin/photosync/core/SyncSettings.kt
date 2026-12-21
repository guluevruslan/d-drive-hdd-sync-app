package photosync.core

/** Настройки прохода синхронизации. */
data class SyncSettings(
    val target: Target,
    val driveAfterDays: Int,
    val folders: Set<String>,
    val startFromMillis: Long,
) {
    enum class Target { AUTO, PI_ONLY, DRIVE_ONLY }
}
