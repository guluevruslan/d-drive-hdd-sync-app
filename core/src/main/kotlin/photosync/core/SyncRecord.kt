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
    /** Пользователь пометил «не отправлять». */
    val excluded: Boolean = false,
    /** Пользователь пометил «отправить», даже если файл вне выбранных папок или старше даты начала. */
    val forced: Boolean = false,
    /** Когда файл впервые получил отметку piUploaded или driveUploaded. */
    val uploadedAtMillis: Long? = null,
)
