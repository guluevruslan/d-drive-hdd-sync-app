package photosync.core

/**
 * Состояние одного файла в базе. Два статуса независимы: файл мог уйти
 * в Drive, но не на Pi (и наоборот).
 */
data class SyncRecord(
    val mediaId: Long,
    val size: Long,
    val modifiedMillis: Long,
    val firstSeenMillis: Long,
    val sha256: String?,
    val piUploaded: Boolean,
    val driveUploaded: Boolean,
)
