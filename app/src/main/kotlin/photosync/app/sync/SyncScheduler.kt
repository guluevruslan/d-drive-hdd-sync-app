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
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * Планирование фоновых проходов: раз в сутки ночью и по кнопке «отправить сейчас».
 * [now] подменяется в тестах, чтобы задержка до ночи была детерминированной.
 */
class SyncScheduler(
    private val workManager: WorkManager,
    private val now: () -> ZonedDateTime = ZonedDateTime::now,
) {

    /** Ночная периодическая задача: Wi-Fi без трафика, по настройке — зарядка. */
    fun scheduleNightly(requireCharging: Boolean) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delayUntilNight(now()).toMillis(), TimeUnit.MILLISECONDS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.UNMETERED)
                    .setRequiresCharging(requireCharging)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)
            .build()
        workManager.enqueueUniquePeriodicWork(NIGHTLY_WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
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
    }
}
