package photosync.core

/** Причина, по которой проход остановился. Всегда одна — первая. */
enum class StopReason { CANCELLED, UNAUTHORIZED, ARCHIVE_UNAVAILABLE, NO_SPACE, CONNECTION, CLOUD }

/** Итог одного прохода синхронизации. */
data class SyncReport(
    val sentToPi: Int,
    val sentToDrive: Int,
    /** Файл не загружался, но уже отмечен: хеш найден в другой записи или на цели. */
    val alreadyThere: Int,
    val failed: Int,
    /** Подходящие файлы, оставшиеся без статуса в конце прохода. */
    val waiting: Int,
    val ping: PingResult?,
    val stop: StopReason?,
)
