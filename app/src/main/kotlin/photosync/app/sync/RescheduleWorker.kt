package photosync.app.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.first
import photosync.app.PhotoSyncApp

/**
 * Переносит ночную периодическую задачу на 2:00 вне её самой.
 * Если ночная задача ещё выполняется, повторяет попытку позже.
 */
class RescheduleWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as PhotoSyncApp).container
        container.log.enabled = container.settingsStore.settings.first().debugLog
        val state = WorkManager.getInstance(applicationContext)
            .getWorkInfosForUniqueWorkFlow(SyncScheduler.NIGHTLY_WORK)
            .first()
            .firstOrNull()
            ?.state
        if (state == WorkInfo.State.RUNNING) {
            container.log.log("Reschedule", "ночная задача ещё идёт, повтор")
            return Result.retry()
        }
        container.scheduler.scheduleNightly(container.settingsStore.settings.first().requireCharging)
        return Result.success()
    }
}
