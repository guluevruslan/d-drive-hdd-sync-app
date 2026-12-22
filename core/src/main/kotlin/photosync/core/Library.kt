package photosync.core

/** Состояние файла с точки зрения библиотеки приложения. */
enum class ItemState { SENT, EXCLUDED, PENDING, OTHER }

/** Пометка пользователя для файла. */
enum class Mark { SEND, EXCLUDE, INCLUDE }

/** Сводка по файлам библиотеки. */
data class Overview(
    val pendingCount: Int,
    val pendingBytes: Long,
    val onPi: Int,
    val viaDrive: Int,
    val lastWeek: Int,
    val excluded: Int,
)
