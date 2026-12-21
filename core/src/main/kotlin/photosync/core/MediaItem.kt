package photosync.core

/** Файл из MediaStore. Все времена — миллисекунды Unix. */
data class MediaItem(
    val id: Long,
    val name: String,
    val folder: String,
    val size: Long,
    val modifiedMillis: Long,
    val takenMillis: Long?,
    val addedMillis: Long,
    val mimeType: String,
) {
    /** Время съёмки, если оно есть и положительно, иначе время изменения. */
    val bestTimeMillis: Long
        get() = if (takenMillis != null && takenMillis > 0) takenMillis else modifiedMillis
}
