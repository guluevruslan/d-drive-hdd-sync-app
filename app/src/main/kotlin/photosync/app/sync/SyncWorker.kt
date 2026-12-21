package photosync.app.sync

import android.app.Notification
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import photosync.app.PhotoSyncApp
import photosync.app.R
import photosync.core.StopReason

/**
 * Фоновой проход синхронизации. Уведомление — только статичная строка без токена
 * и адреса Pi. Если Android запретил поднять foreground из фона, проход
 * продолжается без уведомления.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        // Один проход на процесс: второй воркер завершается сразу.
        if (!mutex.tryLock()) return Result.success()
        try {
            try {
                setForeground(getForegroundInfo())
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalStateException) {
                // Android может запретить foreground из фона — работаем без уведомления.
            }
            val status = (applicationContext as PhotoSyncApp).container.syncRunner.run()
            return if (status.stop == StopReason.CONNECTION && runAttemptCount < 3) {
                Result.retry()
            } else {
                Result.success()
            }
        } finally {
            mutex.unlock()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = ForegroundInfo(
        FOREGROUND_ID,
        notification(),
        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
    )

    private fun notification(): Notification =
        Notification.Builder(applicationContext, PhotoSyncApp.SYNC_CHANNEL_ID)
            .setContentTitle(applicationContext.getString(R.string.sync_notification_title))
            .setContentText(applicationContext.getString(R.string.sync_notification_text))
            .setSmallIcon(R.drawable.ic_sync)
            .setOngoing(true)
            .build()

    companion object {
        /** Общий на процесс: проходы не должны идти параллельно. */
        private val mutex = Mutex()

        /** Идентификатор уведомления foreground-сервиса; воркеры делят одно уведомление. */
        private const val FOREGROUND_ID = 1
    }
}
