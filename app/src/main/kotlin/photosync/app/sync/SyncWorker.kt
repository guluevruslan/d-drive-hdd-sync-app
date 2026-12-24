package photosync.app.sync

import android.app.Notification
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import android.app.usage.UsageStatsManager
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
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
        val container = (applicationContext as PhotoSyncApp).container
        val log = container.log
        val kind = if (SyncScheduler.NIGHTLY_TAG in tags) "nightly" else "manual"
        var locked = false
        try {
            log.enabled = container.settingsStore.settings.first().debugLog
            log.log("Worker", "старт ($kind), попытка ${runAttemptCount + 1}")
            log.log("Worker", "устройство: ${deviceState()}")
            // Один проход на процесс: второй воркер ждёт освобождения mutex, а не
            // завершается успехом, иначе период ночной задачи засчитается впустую.
            if (mutex.isLocked) {
                log.log("Worker", "жду другой проход")
            }
            mutex.lock()
            locked = true
            try {
                setForeground(getForegroundInfo())
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalStateException) {
                // Android может запретить foreground из фона — работаем без уведомления.
            }
            val status = container.syncRunner.run()
            if (isStopped) {
                log.log("Worker", "остановлен системой, stopReason=$stopReason")
            }
            val retry = status.stop == StopReason.CONNECTION && runAttemptCount < 3
            log.log(
                "Worker",
                "итог stop=${status.stop?.name ?: "нет"}, " +
                    "result=${if (retry) "RETRY" else "SUCCESS"}, retry=$retry",
            )
            if (retry) return Result.retry()
            // Ночная периодическая задача: после прохода переносим её на 2:00 отдельной
            // задачей, а не изнутри работающей периодической: WorkManager сбрасывает
            // override такой задачи после её завершения. При retry не переносим.
            if (SyncScheduler.NIGHTLY_TAG in tags) {
                container.scheduler.scheduleReschedule()
            }
            return Result.success()
        } catch (e: CancellationException) {
            log.log("Worker", "остановлен системой, stopReason=$stopReason")
            throw e
        } finally {
            if (locked) mutex.unlock()
        }
    }

    /** Состояние устройства одной строкой; каждое значение — в своём try, ошибка → «?». */
    private fun deviceState(): String {
        fun read(block: () -> Any?): String = try {
            block()?.toString() ?: "?"
        } catch (_: Exception) {
            "?"
        }
        val ctx = applicationContext
        return listOf(
            "idle=${read { ctx.getSystemService(PowerManager::class.java)?.isDeviceIdleMode }}",
            "powerSave=${read { ctx.getSystemService(PowerManager::class.java)?.isPowerSaveMode }}",
            "ignoreBatteryOpt=${read {
                ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName)
            }}",
            "charging=${read { ctx.getSystemService(BatteryManager::class.java)?.isCharging }}",
            "standbyBucket=${read { ctx.getSystemService(UsageStatsManager::class.java)?.appStandbyBucket }}",
            "unmetered=${read {
                val cm = ctx.getSystemService(ConnectivityManager::class.java)
                if (cm == null) {
                    false
                } else {
                    cm.getNetworkCapabilities(cm.activeNetwork)
                        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ?: false
                }
            }}",
        ).joinToString(", ")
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
