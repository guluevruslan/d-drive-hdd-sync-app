package photosync.app

import android.content.Context
import androidx.work.WorkManager
import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import photosync.app.data.RoomSyncStore
import photosync.app.data.SyncDatabase
import photosync.app.log.AppLog
import photosync.app.media.MediaStoreSource
import photosync.app.media.MediaStoreThumbnails
import photosync.app.settings.KeystoreTokenCipher
import photosync.app.settings.SettingsStore
import photosync.app.settings.settingsDataStore
import photosync.app.sync.GoogleDriveAuth
import photosync.app.sync.SyncRunner
import photosync.app.sync.SyncScheduler
import photosync.app.sync.SyncStatusStore
import photosync.app.sync.statusDataStore
import photosync.core.DriveApi
import photosync.core.DriveClient

/** Зависимости приложения: по одному экземпляру на процесс, создаются при первом обращении. */
class AppContainer(context: Context) {
    private val context = context.applicationContext ?: context

    val settingsStore by lazy { SettingsStore(this.context.settingsDataStore, KeystoreTokenCipher()) }
    val statusStore by lazy { SyncStatusStore(this.context.statusDataStore) }
    val database by lazy { SyncDatabase.create(this.context) }
    val mediaSource by lazy { MediaStoreSource(this.context) }
    val thumbnails by lazy { MediaStoreThumbnails(this.context) }
    val httpClient by lazy { OkHttpClient() }
    val log by lazy { AppLog(File(this.context.filesDir, "logs")) }

    val scheduler by lazy { SyncScheduler(WorkManager.getInstance(this.context), log = log::log) }

    val syncRunner by lazy {
        SyncRunner(
            settingsStore = settingsStore,
            statusStore = statusStore,
            store = { RoomSyncStore(database.recordDao()) },
            source = mediaSource,
            httpClient = httpClient,
            cloudFactory = { client, isStopped ->
                DriveClient(DriveApi(GoogleDriveAuth(this.context) { markDriveSignIn() }, client), isStopped)
            },
            log = log::log,
        )
    }

    /** Google попросил войти снова: проход в Drive остановлен до повторного входа. */
    private fun markDriveSignIn() {
        runBlocking { settingsStore.update { it.copy(driveNeedsSignIn = true) } }
    }
}
