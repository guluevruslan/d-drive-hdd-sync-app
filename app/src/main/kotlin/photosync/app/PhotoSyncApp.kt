package photosync.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class PhotoSyncApp : Application() {
    /** Общие зависимости экранов и фоновой работы. */
    val container by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(
            SYNC_CHANNEL_ID,
            getString(R.string.sync_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        /** Канал уведомления рабочего прохода; создаётся до первого показа. */
        const val SYNC_CHANNEL_ID = "sync"
    }
}
