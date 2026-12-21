package photosync.app.sync

import photosync.core.PingResult
import photosync.core.StopReason
import photosync.core.SyncReport

/** Чем закончился проход. */
enum class RunResult { OK, NOT_CONFIGURED, NO_MEDIA_ACCESS, MEDIA_UNAVAILABLE, FAILED }

/** Итог одного прохода для экрана: счётчики, пинг, причина остановки и время последнего успеха. */
data class SyncStatus(
    val finishedAtMillis: Long,
    val result: RunResult,
    val sentToPi: Int = 0,
    val sentToDrive: Int = 0,
    val alreadyThere: Int = 0,
    val failed: Int = 0,
    val waiting: Int = 0,
    val ping: PingResult? = null,
    val stop: StopReason? = null,
    /** Время последнего успешного прохода; хранилище ведёт его само, из аргумента не берётся. */
    val lastSuccessMillis: Long? = null,
)

/** Итог прохода, завершившегося успешно. lastSuccessMillis задаст хранилище при сохранении. */
fun SyncReport.toStatus(finishedAtMillis: Long): SyncStatus = SyncStatus(
    finishedAtMillis = finishedAtMillis,
    result = RunResult.OK,
    sentToPi = sentToPi,
    sentToDrive = sentToDrive,
    alreadyThere = alreadyThere,
    failed = failed,
    waiting = waiting,
    ping = ping,
    stop = stop,
    lastSuccessMillis = null,
)
