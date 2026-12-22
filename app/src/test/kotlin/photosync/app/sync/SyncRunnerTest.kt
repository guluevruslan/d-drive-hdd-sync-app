package photosync.app.sync

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import photosync.app.media.CAMERA_FOLDER
import photosync.app.settings.SettingsStore
import photosync.app.settings.TokenCipher
import photosync.core.CloudStoppedException
import photosync.core.CloudTarget
import photosync.core.MediaItem
import photosync.core.MediaSource
import photosync.core.PiConfig
import photosync.core.StopReason
import photosync.core.SyncRecord
import photosync.core.SyncSettings
import photosync.core.SyncStore

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SyncRunnerTest {
    private companion object {
        const val ARCHIVE_ID = "archive-1"
        const val WAIT_SECONDS = 10L
    }

    private class PlainCipher : TokenCipher {
        override fun encrypt(text: String) = text
        override fun decrypt(data: String): String? = data
    }

    private class MemoryStore : SyncStore {
        val records = LinkedHashMap<Long, SyncRecord>()
        override fun all() = records.values.toList()
        override fun put(record: SyncRecord) {
            records[record.mediaId] = record
        }
        override fun delete(mediaId: Long) {
            records.remove(mediaId)
        }
    }

    private class FakeSource(private val listing: () -> List<MediaItem>) : MediaSource {
        override fun list() = listing()
        override fun open(item: MediaItem): InputStream = ByteArrayInputStream(content(item))
    }

    private class FakeCloud : CloudTarget {
        val uploaded = CopyOnWriteArrayList<String>()
        override fun exists(sha256: String) = false
        override fun upload(sha256: String, item: MediaItem, open: () -> InputStream) {
            open().use { it.readBytes() }
            uploaded += item.name
        }
    }

    private lateinit var scope: CoroutineScope
    private lateinit var settingsStore: SettingsStore
    private lateinit var statusStore: SyncStatusStore
    private val syncStore = MemoryStore()

    @Before
    fun setUp() {
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        settingsStore = SettingsStore(PreferenceDataStoreFactory.create(scope = scope) { tempFile() }, PlainCipher())
        statusStore = SyncStatusStore(PreferenceDataStoreFactory.create(scope = scope) { tempFile() })
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun withoutPiAndCloudIsNotConfigured() = runBlocking<Unit> {
        settingsStore.update { it.copy(startFromMillis = 0) }

        val status = runner(source(1)).run()

        assertEquals(RunResult.NOT_CONFIGURED, status.result)
        assertEquals(RunResult.NOT_CONFIGURED, statusStore.status.first()!!.result)
    }

    @Test
    fun withoutStartDateIsNotConfigured() = runBlocking<Unit> {
        assertEquals(RunResult.NOT_CONFIGURED, runner(source(1), FakeCloud()).run().result)
    }

    @Test
    fun missingPermissionIsNoMediaAccess() = runBlocking<Unit> {
        driveOnly()
        runner(FakeSource { throw SecurityException("нет доступа") }, FakeCloud()).run()
        assertEquals(RunResult.NO_MEDIA_ACCESS, statusStore.status.first()!!.result)
    }

    @Test
    fun brokenMediaStoreIsMediaUnavailable() = runBlocking<Unit> {
        driveOnly()
        runner(FakeSource { throw IOException("сбой") }, FakeCloud()).run()
        assertEquals(RunResult.MEDIA_UNAVAILABLE, statusStore.status.first()!!.result)
    }

    @Test
    fun unexpectedErrorIsFailed() = runBlocking<Unit> {
        driveOnly()
        runner(FakeSource { throw IllegalStateException("сбой") }, FakeCloud()).run()
        assertEquals(RunResult.FAILED, statusStore.status.first()!!.result)
    }

    @Test
    fun successfulPassSavesStatus() = runBlocking<Unit> {
        driveOnly()
        val cloud = FakeCloud()

        runner(source(2), cloud).run()

        val saved = statusStore.status.first()!!
        assertEquals(RunResult.OK, saved.result)
        assertEquals(2, saved.sentToDrive)
        assertEquals(0, saved.waiting)
        assertNull(saved.stop)
        assertEquals(saved.finishedAtMillis, saved.lastSuccessMillis)
        assertEquals(listOf("1.jpg", "2.jpg"), cloud.uploaded.toList().sorted())
    }

    @Test
    fun cancelInterruptsHangingUploadAndSavesStatus() = runBlocking<Unit> {
        val uploadStarted = CountDownLatch(1)
        val releaseServer = CountDownLatch(1)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.method) {
                "GET" -> MockResponse(body = ARCHIVE_ID)
                "HEAD" -> MockResponse(code = 404)
                else -> {
                    uploadStarted.countDown()
                    releaseServer.await(WAIT_SECONDS * 3, TimeUnit.SECONDS)
                    MockResponse(code = 201)
                }
            }
        }
        server.start()
        try {
            settingsStore.update { it.copy(target = SyncSettings.Target.PI_ONLY, startFromMillis = 0) }
            settingsStore.savePi(PiConfig(server.url("/").toString().toHttpUrl(), "test-token", ARCHIVE_ID))
            val runner = runner(source(2))

            val job = launch(Dispatchers.Default) { runner.run() }
            val started = withContext(Dispatchers.IO) { uploadStarted.await(WAIT_SECONDS, TimeUnit.SECONDS) }
            assertTrue("загрузка началась", started)
            job.cancel()
            withTimeout(TimeUnit.SECONDS.toMillis(WAIT_SECONDS)) { job.join() }

            val saved = statusStore.status.first()!!
            assertEquals(StopReason.CANCELLED, saved.stop)
            assertEquals(2, saved.waiting)
            assertNull(saved.lastSuccessMillis)
            assertTrue("ни один файл не отмечен", syncStore.records.values.none { it.piUploaded })
        } finally {
            releaseServer.countDown()
            server.close()
        }
    }

    @Test
    fun driveDisabledDoesNotCreateCloud() = runBlocking<Unit> {
        settingsStore.update { it.copy(target = SyncSettings.Target.DRIVE_ONLY, startFromMillis = 0) }
        var factoryCalls = 0

        val status = runner(source(2), cloudFactory = { _, _ ->
            factoryCalls++
            FakeCloud()
        }).run()

        assertEquals(RunResult.NOT_CONFIGURED, status.result)
        assertEquals(0, factoryCalls)
    }

    @Test
    fun driveEnabledUsesPassClientAndUploadsToCloud() = runBlocking<Unit> {
        driveOnly()
        val cloud = FakeCloud()
        var receivedClient: OkHttpClient? = null
        var stoppedAtCreate: Boolean? = null

        val status = runner(source(2), cloudFactory = { client, isStopped ->
            receivedClient = client
            stoppedAtCreate = isStopped()
            cloud
        }).run()

        assertEquals(RunResult.OK, status.result)
        assertNotNull("облако создано с клиентом прохода", receivedClient)
        assertEquals("флаг остановки на старте", false, stoppedAtCreate)
        assertEquals(2, status.sentToDrive)
        assertEquals(listOf("1.jpg", "2.jpg"), cloud.uploaded.toList().sorted())
    }

    @Test
    fun driveNeedsSignInDoesNotCreateCloud() = runBlocking<Unit> {
        settingsStore.update {
            it.copy(
                target = SyncSettings.Target.DRIVE_ONLY,
                startFromMillis = 0,
                driveEnabled = true,
                driveNeedsSignIn = true,
            )
        }
        var factoryCalls = 0

        val status = runner(source(2), cloudFactory = { _, _ ->
            factoryCalls++
            FakeCloud()
        }).run()

        assertEquals(RunResult.NOT_CONFIGURED, status.result)
        assertEquals(0, factoryCalls)
    }

    @Test
    fun cloudStopEndsPassWithCloudReason() = runBlocking<Unit> {
        driveOnly()
        val cloud = object : CloudTarget {
            override fun exists(sha256: String): Boolean =
                throw CloudStoppedException("Drive: нужен вход в Google")

            override fun upload(sha256: String, item: MediaItem, open: () -> InputStream) =
                throw CloudStoppedException("Drive: нужен вход в Google")
        }

        val status = runner(source(2), cloud).run()

        assertEquals(StopReason.CLOUD, status.stop)
        assertEquals(2, status.waiting)
    }

    private suspend fun driveOnly() {
        settingsStore.update {
            it.copy(
                target = SyncSettings.Target.DRIVE_ONLY,
                startFromMillis = 0,
                driveEnabled = true,
            )
        }
    }

    private fun runner(
        source: MediaSource,
        cloud: CloudTarget? = null,
        cloudFactory: ((OkHttpClient, () -> Boolean) -> CloudTarget)? =
            cloud?.let { target -> { _, _ -> target } },
    ) = SyncRunner(
        settingsStore = settingsStore,
        statusStore = statusStore,
        store = { syncStore },
        source = source,
        httpClient = OkHttpClient(),
        cloudFactory = cloudFactory,
    )

    private fun source(count: Int) = FakeSource { (1L..count).map(::item) }

    private fun tempFile(): File =
        File.createTempFile("runner", ".preferences_pb").apply { deleteOnExit() }
}

private fun content(item: MediaItem) = "photo-${item.id}".toByteArray()

private fun item(id: Long) = MediaItem(
    id = id,
    name = "$id.jpg",
    folder = CAMERA_FOLDER,
    size = "photo-$id".length.toLong(),
    modifiedMillis = 1_700_000_000_000L,
    takenMillis = null,
    addedMillis = 1_700_000_000_000L,
    mimeType = "image/jpeg",
)
