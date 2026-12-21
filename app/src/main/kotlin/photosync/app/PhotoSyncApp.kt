package photosync.app

import android.app.Application

class PhotoSyncApp : Application() {
    /** Общие зависимости экранов и фоновой работы. */
    val container by lazy { AppContainer(this) }
}
