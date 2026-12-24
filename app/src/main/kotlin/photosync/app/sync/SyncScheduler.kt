package photosync.app.sync

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

/**
 * Планирование фоновых проходов: раз в сутки ночью и по кнопке «отправить сейчас».
 * [now] подменяется в тестах, чтобы задержка до ночи была детерминированной.
 * [log] получает строки журнала отладки: (тег, сообщение).
 */
class SyncScheduler(
    private val workManager: WorkManager,
    private val log: (String, String) -> Unit = { _, _ -> },
    private val now: () -> ZonedDateTime = ZonedDateTime::now,
) {

    /** Ночная периодическая задача: Wi-Fi без трафика, по настройке — зарядка. */
    fun scheduleNightly(requireCharging: Boolean) {
        // setNextScheduleTimeOverride, а не setInitialDelay: период отсчитывается от
        // прошлого запуска, и без явного времени ночное расписание уплывало бы.
        val current = now()
        val next = current.plus(delayUntilNight(current)).toInstant().toEpochMilli()
        val request = PeriodicWorkRequestBuilder<SyncWorker>(24, TimeUnit.HOURS)
            .setNextScheduleTimeOverride(next)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.UNMETERED)
                    .setRequiresCharging(requireCharging)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)
            .addTag(NIGHTLY_TAG)
            .build()
        log("Scheduler", "ночной проход на ${formatTime(next, current.zone)}, зарядка=$requireCharging")
        workManager.enqueueUniquePeriodicWork(NIGHTLY_WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /**
     * Перенос ночной задачи на 2:00 вне работающей периодической задачи:
     * WorkManager сбрасывает override, если его выставить изнутри неё.
     */
    fun scheduleReschedule() {
        val request = OneTimeWorkRequestBuilder<RescheduleWorker>()
            .setInitialDelay(1, TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 1, TimeUnit.MINUTES)
            .build()
        log("Scheduler", "перенос ночного прохода через 1 мин")
        workManager.enqueueUniqueWork(RESCHEDULE_WORK, ExistingWorkPolicy.REPLACE, request)
    }

    /** Чинит ночное расписание, если задача не стоит на ночь или завершилась. */
    suspend fun ensureNightly(requireCharging: Boolean) {
        val info = workManager.getWorkInfosForUniqueWorkFlow(NIGHTLY_WORK).first().firstOrNull()
        val next = info?.nextScheduleTimeMillis ?: Long.MAX_VALUE
        if (nightlyNeedsReschedule(info?.state, next, now())) {
            log("Scheduler", "ночная задача не на ночь, ставлю заново")
            scheduleNightly(requireCharging)
        }
    }

    /** Ручной проход: без зарядки, только Wi-Fi; повторное нажатие не создаёт второй. */
    fun syncNow() {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.UNMETERED)
                    .build(),
            )
            .build()
        log("Scheduler", "ручной проход")
        workManager.enqueueUniqueWork(SYNC_NOW_WORK, ExistingWorkPolicy.KEEP, request)
    }

    /** Есть ли сейчас проход (ночной или ручной) — для экрана статуса. */
    val running: Flow<Boolean> = combine(
        workManager.getWorkInfosForUniqueWorkFlow(NIGHTLY_WORK),
        workManager.getWorkInfosForUniqueWorkFlow(SYNC_NOW_WORK),
    ) { nightly, manual -> (nightly + manual).any { it.state == WorkInfo.State.RUNNING } }

    companion object {
        const val NIGHTLY_WORK = "sync-nightly"
        const val SYNC_NOW_WORK = "sync-now"
        const val RESCHEDULE_WORK = "sync-nightly-reschedule"

        /** Метка ночной задачи: воркер по ней перепланирует следующий запуск на 2:00. */
        const val NIGHTLY_TAG = "nightly"

        private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        /** Время в миллисекундах в читаемую строку по часовому поясу [zone]. */
        fun formatTime(millis: Long, zone: ZoneId): String =
            TIME_FORMAT.format(Instant.ofEpochMilli(millis).atZone(zone))
    }
}
