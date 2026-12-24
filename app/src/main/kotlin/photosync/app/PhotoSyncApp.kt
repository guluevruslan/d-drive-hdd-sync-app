package photosync.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.work.WorkManager
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import photosync.app.sync.SyncScheduler

class PhotoSyncApp : Application() {
    /** Общие зависимости экранов и фоновой работы. */
    val container by lazy { AppContainer(this) }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(
            SYNC_CHANNEL_ID,
            getString(R.string.sync_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        scope.launch {
            var started = false
            container.settingsStore.settings.collect { settings ->
                container.log.enabled = settings.debugLog
                if (!started) {
                    started = true
                    logProcessStart()
                    if (settings.isPiConfigured) {
                        try {
                            container.scheduler.ensureNightly(settings.requireCharging)
                        } catch (_: Exception) {
                            container.log.log("App", "проверка расписания не удалась")
                        }
                    }
                }
            }
        }
    }

    /** Один раз после первого значения настроек: запуск процесса и состояние ночной задачи. */
    private suspend fun logProcessStart() {
        val log = container.log
        log.log("App", "запуск процесса")
        val infos = try {
            WorkManager.getInstance(this)
                .getWorkInfosForUniqueWorkFlow(SyncScheduler.NIGHTLY_WORK)
                .first()
        } catch (_: Exception) {
            log.log("App", "ночная задача: состояние недоступно")
            return
        }
        if (infos.isEmpty()) {
            log.log("App", "ночная задача не запланирована")
            return
        }
        val zone = ZoneId.systemDefault()
        for (info in infos) {
            val next = if (info.nextScheduleTimeMillis == Long.MAX_VALUE) {
                "нет"
            } else {
                SyncScheduler.formatTime(info.nextScheduleTimeMillis, zone)
            }
            log.log(
                "App",
                "ночная задача: state=${info.state}, next=$next, " +
                    "попытка=${info.runAttemptCount}, stopReason=${info.stopReason}",
            )
        }
    }

    companion object {
        /** Канал уведомления рабочего прохода; создаётся до первого показа. */
        const val SYNC_CHANNEL_ID = "sync"
    }
}
