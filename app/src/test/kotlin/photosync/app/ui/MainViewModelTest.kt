package photosync.app.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import photosync.app.media.CAMERA_FOLDER
import photosync.app.media.MediaFolder
import photosync.app.settings.SettingsStore
import photosync.app.settings.TokenCipher
import photosync.app.sync.RunResult
import photosync.app.sync.SyncStatus
import photosync.app.sync.SyncStatusStore
import photosync.app.setup.SetupError
import photosync.app.setup.SetupState
import photosync.core.MediaItem
import photosync.core.MediaSource
import photosync.core.PiConfig
import photosync.core.ProbeResult
import photosync.core.SyncSettings

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModelTest {
    private companion object {
        const val ADDRESS = "http://192.168.1.10:8080"
        const val OLD_ADDRESS = "http://192.168.1.11:8080"
        const val ARCHIVE_ID = "11111111-2222-3333-4444-555555555555"
        const val OLD_ARCHIVE_ID = "99999999-8888-7777-6666-555555555555"
        const val TOKEN = "secret-token-value-0123456789abcdef"
        const val OLD_TOKEN = "old-token-value-0123456789abcdef00"
        const val CLOCK_MILLIS = 1_700_000_000_000L
    }

    private class MutableClock(var millis: Long) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?): Clock = this
        override fun instant(): Instant = Instant.ofEpochMilli(millis)
    }

    private class FakeCipher : TokenCipher {
        override fun encrypt(text: String): String = "enc:" + text.reversed()
        override fun decrypt(data: String): String? =
            if (data.startsWith("enc:")) data.removePrefix("enc:").reversed() else null
    }

    private class FakeSource(
        var provider: () -> List<MediaItem> = { emptyList() },
    ) : MediaSource {
        override fun list(): List<MediaItem> = provider()
        override fun open(item: MediaItem): InputStream = error("не используется")
    }

    private lateinit var settingsFile: File
    private lateinit var statusFile: File
    private lateinit var scope: CoroutineScope
    private lateinit var settingsStore: SettingsStore
    private lateinit var statusStore: SyncStatusStore
    private lateinit var cipher: FakeCipher
    private lateinit var clock: MutableClock
    private lateinit var source: FakeSource
    private val running = MutableStateFlow(false)
    private val scheduleCalls = CopyOnWriteArrayList<Boolean>()
    private var syncCalls = 0
    private var probeResult: ProbeResult = ProbeResult.Found(ARCHIVE_ID)
    private var checkTokenError: SetupError? = null
    private var probeFn: (HttpUrl) -> ProbeResult = { probeResult }
    private var checkTokenFn: (PiConfig) -> SetupError? = { checkTokenError }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        settingsFile = File.createTempFile("vm-settings", ".preferences_pb").apply { deleteOnExit() }
        statusFile = File.createTempFile("vm-status", ".preferences_pb").apply { deleteOnExit() }
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        cipher = FakeCipher()
        clock = MutableClock(CLOCK_MILLIS)
        settingsStore = SettingsStore(createDataStore(settingsFile), cipher, clock)
        statusStore = SyncStatusStore(createDataStore(statusFile))
        source = FakeSource()
        scheduleCalls.clear()
        syncCalls = 0
        probeResult = ProbeResult.Found(ARCHIVE_ID)
        checkTokenError = null
        probeFn = { probeResult }
        checkTokenFn = { checkTokenError }
        running.value = false
    }

    private fun createDataStore(file: File): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = scope) { file }

    @After
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
        settingsFile.delete()
        statusFile.delete()
    }

    private fun viewModel(io: CoroutineDispatcher = Dispatchers.Unconfined) = MainViewModel(
        settingsStore = settingsStore,
        statusStore = statusStore,
        source = source,
        running = running,
        scheduleNightly = { scheduleCalls += it },
        syncNow = { syncCalls++ },
        probe = { url -> probeFn(url) },
        checkToken = { config -> checkTokenFn(config) },
        clock = clock,
        io = io,
    )

    private suspend fun <T> Flow<T>.await(predicate: (T) -> Boolean): T =
        withTimeout(5_000) { first(predicate) }

    private suspend fun awaitScheduleCalls(expected: List<Boolean>) {
        withTimeout(5_000) {
            while (scheduleCalls.toList() != expected) delay(10)
        }
        assertEquals(expected, scheduleCalls.toList())
    }

    private fun piConfig(address: String = ADDRESS, token: String = TOKEN, archiveId: String = ARCHIVE_ID) =
        PiConfig(address.toHttpUrl(), token, archiveId)

    private fun item(id: Long, folder: String) = MediaItem(
        id = id,
        name = "file$id.jpg",
        folder = folder,
        size = 100,
        modifiedMillis = 1,
        takenMillis = null,
        addedMillis = 1,
        mimeType = "image/jpeg",
    )

    // --- Первый экран ---

    @Test
    fun `first screen is setup when pi is not configured`() = runBlocking {
        val vm = viewModel()

        assertNull(vm.screen.value)
        assertEquals(Screen.SETUP, vm.screen.await { it != null })
        assertNotNull(vm.settings.await { it != null })
        assertTrue("при запуске ночная задача не перепланируется", scheduleCalls.isEmpty())
    }

    @Test
    fun `first screen is status when pi is already configured`() = runBlocking {
        settingsStore.savePi(piConfig())
        val vm = viewModel()

        assertEquals(Screen.STATUS, vm.screen.await { it != null })
        assertTrue("при запуске ночная задача не перепланируется", scheduleCalls.isEmpty())
    }

    // --- Настройка ---

    @Test
    fun `successful manual setup saves pi schedules nightly once and opens status`() = runBlocking {
        settingsStore.update { it.copy(requireCharging = true) }
        val vm = viewModel()

        vm.onManual(ADDRESS, TOKEN)
        vm.setup.await { it is SetupState.Confirm }
        val confirm = vm.setup.value as SetupState.Confirm
        assertEquals(ARCHIVE_ID, confirm.archiveId)
        assertNull("до подтверждения Pi не сохранён", settingsStore.piConfig())

        vm.onConfirm()
        vm.setup.await { it == SetupState.Done }
        assertEquals(Screen.STATUS, vm.screen.await { it == Screen.STATUS })

        val saved = settingsStore.piConfig()
        assertNotNull(saved)
        assertEquals(ARCHIVE_ID, saved!!.archiveId)
        assertEquals(TOKEN, saved.token)
        assertEquals(1, scheduleCalls.size)
        assertEquals(true, scheduleCalls.single())
        assertFalse("токен не попадает в состояние", vm.setup.value.toString().contains(TOKEN))
    }

    @Test
    fun `manual setup failure shows error and keeps input`() = runBlocking {
        checkTokenError = SetupError.WRONG_TOKEN
        val vm = viewModel()

        vm.onManual(ADDRESS, TOKEN)
        vm.setup.await { it is SetupState.Confirm }
        vm.onConfirm()
        assertEquals(SetupState.Input(SetupError.WRONG_TOKEN), vm.setup.await { it is SetupState.Input })

        assertNull(settingsStore.piConfig())
        assertEquals(Screen.SETUP, vm.screen.await { it != null })
        assertTrue(scheduleCalls.isEmpty())
        assertFalse(vm.setup.value.toString().contains(TOKEN))
    }

    @Test
    fun `reconnect cancels unfinished old check and keeps old pi until saved`() = runBlocking {
        settingsStore.savePi(piConfig(address = OLD_ADDRESS, token = OLD_TOKEN, archiveId = OLD_ARCHIVE_ID))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        checkTokenFn = {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
            null
        }
        val vm = viewModel(io = Dispatchers.Default)
        assertEquals(Screen.STATUS, vm.screen.await { it != null })

        val qr = "photosync:setup?v=1&url=${URLEncoder.encode(ADDRESS, "UTF-8")}" +
            "&token=$TOKEN&id=$ARCHIVE_ID"
        vm.onQr(qr)
        assertTrue("проверка старого потока началась", entered.await(5, TimeUnit.SECONDS))

        vm.reconnect()
        assertEquals(SetupState.Input(null), vm.setup.await { it == SetupState.Input(null) })
        assertEquals(Screen.SETUP, vm.screen.value)
        // Старые настройки Pi остаются до сохранения новых.
        assertEquals(OLD_ARCHIVE_ID, settingsStore.piConfig()!!.archiveId)

        release.countDown()
        // Даём отменённой проверке завершиться: она не должна ни сохранить Pi,
        // ни перевести старый поток в Done/STATUS.
        delay(300)
        assertEquals(OLD_ARCHIVE_ID, settingsStore.piConfig()!!.archiveId)
        assertEquals(OLD_ADDRESS.toHttpUrl(), settingsStore.piConfig()!!.baseUrl)
        assertEquals(Screen.SETUP, vm.screen.value)
        assertEquals(SetupState.Input(null), vm.setup.value)
        assertTrue(scheduleCalls.isEmpty())
    }

    @Test
    fun `cancel returns to input only from confirm`() = runBlocking {
        val vm = viewModel()
        vm.onManual(ADDRESS, "short")
        vm.setup.await { it is SetupState.Input }
        vm.onManual(ADDRESS, TOKEN)
        vm.setup.await { it is SetupState.Confirm }

        vm.onCancel()
        assertEquals(SetupState.Input(null), vm.setup.await { it == SetupState.Input(null) })
        vm.onConfirm()
        delay(100)
        assertNull(settingsStore.piConfig())
    }

    // --- Переходы ---

    @Test
    fun `open and back move between screens`() = runBlocking {
        val vm = viewModel()
        vm.screen.await { it != null }

        vm.open(Screen.SETTINGS)
        assertEquals(Screen.SETTINGS, vm.screen.value)
        assertTrue(vm.back())
        assertEquals(Screen.STATUS, vm.screen.value)

        vm.open(Screen.FOLDERS)
        assertEquals(Screen.FOLDERS, vm.screen.value)
        assertTrue(vm.back())
        assertEquals(Screen.STATUS, vm.screen.value)

        // Pi не настроен — с SETUP назад нельзя.
        vm.reconnect()
        assertEquals(Screen.SETUP, vm.screen.value)
        assertFalse(vm.back())
        assertEquals(Screen.SETUP, vm.screen.value)
    }

    @Test
    fun `back from setup works when pi is configured`() = runBlocking {
        settingsStore.savePi(piConfig())
        val vm = viewModel()
        vm.screen.await { it != null }

        vm.reconnect()
        assertEquals(Screen.SETUP, vm.screen.value)
        assertTrue(vm.back())
        assertEquals(Screen.STATUS, vm.screen.value)
    }

    // --- Изменения настроек ---

    @Test
    fun `settings changes are persisted without losing rapid updates`() = runBlocking {
        val vm = viewModel()
        vm.settings.await { it != null }

        vm.setTarget(SyncSettings.Target.DRIVE_ONLY)
        vm.setTarget(SyncSettings.Target.PI_ONLY)
        vm.setDriveAfterDays(5)
        vm.toggleFolder("DCIM/X/", true)
        vm.toggleFolder("DCIM/Y/", true)
        vm.setStartFrom(StartFrom.NewOnly)

        val s = settingsStore.settings.await {
            it.target == SyncSettings.Target.PI_ONLY &&
                it.driveAfterDays == 5 &&
                it.folders.containsAll(setOf("DCIM/X/", "DCIM/Y/")) &&
                it.startFromMillis == CLOCK_MILLIS
        }
        assertTrue(CAMERA_FOLDER in s.folders)

        vm.toggleFolder("DCIM/X/", false)
        val afterToggleOff = settingsStore.settings.await {
            it.folders == setOf(CAMERA_FOLDER, "DCIM/Y/")
        }
        assertEquals(setOf(CAMERA_FOLDER, "DCIM/Y/"), afterToggleOff.folders)

        vm.setStartFrom(StartFrom.All)
        assertEquals(0L, settingsStore.settings.await { it.startFromMillis == 0L }.startFromMillis)

        vm.setStartFrom(StartFrom.Date(123_456L))
        assertEquals(123_456L, settingsStore.settings.await { it.startFromMillis == 123_456L }.startFromMillis)

        clock.millis = CLOCK_MILLIS + 1000
        vm.setStartFrom(StartFrom.NewOnly)
        assertEquals(
            CLOCK_MILLIS + 1000,
            settingsStore.settings.await { it.startFromMillis == CLOCK_MILLIS + 1000 }.startFromMillis,
        )
    }

    @Test
    fun `drive after days is clamped to 0 to 30`() = runBlocking {
        val vm = viewModel()
        vm.settings.await { it != null }

        vm.setDriveAfterDays(99)
        assertEquals(30, settingsStore.settings.await { it.driveAfterDays == 30 }.driveAfterDays)

        vm.setDriveAfterDays(-4)
        assertEquals(0, settingsStore.settings.await { it.driveAfterDays == 0 }.driveAfterDays)
    }

    @Test
    fun `require charging is saved and reschedules nightly`() = runBlocking {
        val vm = viewModel()
        vm.settings.await { it != null }

        vm.setRequireCharging(true)
        settingsStore.settings.await { it.requireCharging }
        vm.settings.await { it?.requireCharging == true }
        awaitScheduleCalls(listOf(true))

        vm.setRequireCharging(false)
        settingsStore.settings.await { !it.requireCharging }
        vm.settings.await { it?.requireCharging == false }
        awaitScheduleCalls(listOf(true, false))
    }

    @Test
    fun `start sync calls syncNow`() = runBlocking {
        val vm = viewModel()
        vm.startSync()
        assertEquals(1, syncCalls)
    }

    // --- Папки ---

    @Test
    fun `first refresh remembers all folders and announces nothing new`() = runBlocking {
        source.provider = {
            listOf(
                item(1, CAMERA_FOLDER),
                item(2, CAMERA_FOLDER),
                item(3, "DCIM/Other/"),
            )
        }
        val vm = viewModel()
        vm.settings.await { it != null }

        vm.refreshFolders()
        val folders = vm.folders.await { it != null }
        assertEquals(
            listOf(MediaFolder(CAMERA_FOLDER, 2), MediaFolder("DCIM/Other/", 1)),
            folders,
        )
        val s = settingsStore.settings.await { it.knownFolders == setOf(CAMERA_FOLDER, "DCIM/Other/") }
        assertEquals(setOf(CAMERA_FOLDER, "DCIM/Other/"), s.knownFolders)
        assertEquals(emptyList<String>(), vm.newFolders.await { it.isEmpty() })
    }

    @Test
    fun `new folders exclude known and selected ones and opening folders marks them known`() = runBlocking {
        // Известна только камера; папка Y выбрана в настройках, но не просмотрена.
        settingsStore.update {
            it.copy(
                knownFolders = setOf(CAMERA_FOLDER),
                folders = setOf("DCIM/Y/"),
            )
        }
        source.provider = {
            listOf(
                item(1, CAMERA_FOLDER),
                item(2, "DCIM/Y/"),
                item(3, "DCIM/New/"),
            )
        }
        val vm = viewModel()
        vm.settings.await { it != null }

        vm.refreshFolders()
        vm.folders.await { it != null }
        assertEquals(listOf("DCIM/New/"), vm.newFolders.await { it.isNotEmpty() })

        vm.open(Screen.FOLDERS)
        assertEquals(Screen.FOLDERS, vm.screen.value)
        val s = settingsStore.settings.await { "DCIM/New/" in it.knownFolders.orEmpty() }
        assertEquals(setOf(CAMERA_FOLDER, "DCIM/New/", "DCIM/Y/"), s.knownFolders)
        assertEquals(emptyList<String>(), vm.newFolders.await { it.isEmpty() })
    }

    @Test
    fun `refresh access errors give empty list and keep known folders`() = runBlocking {
        source.provider = { listOf(item(1, "DCIM/A/"), item(2, "DCIM/B/")) }
        val vm = viewModel()
        vm.settings.await { it != null }

        vm.refreshFolders()
        assertEquals(
            listOf(MediaFolder("DCIM/A/", 1), MediaFolder("DCIM/B/", 1)),
            vm.folders.await { it != null },
        )
        settingsStore.settings.await { it.knownFolders == setOf("DCIM/A/", "DCIM/B/") }

        // IOException: пустой список, известные папки не меняются.
        source.provider = { throw IOException("нет доступа") }
        vm.refreshFolders()
        assertEquals(emptyList<MediaFolder>(), vm.folders.await { it == emptyList<MediaFolder>() })
        delay(100)
        assertEquals(setOf("DCIM/A/", "DCIM/B/"), settingsStore.settings.first().knownFolders)
        assertEquals(emptyList<String>(), vm.newFolders.value)

        // Успех: A известна, C новая.
        source.provider = { listOf(item(1, "DCIM/A/"), item(3, "DCIM/C/")) }
        vm.refreshFolders()
        vm.folders.await { it?.map { f -> f.path } == listOf("DCIM/A/", "DCIM/C/") }
        assertEquals(listOf("DCIM/C/"), vm.newFolders.await { it.isNotEmpty() })

        // SecurityException: пустой список, известные папки не меняются.
        source.provider = { throw SecurityException("permission") }
        vm.refreshFolders()
        assertEquals(emptyList<MediaFolder>(), vm.folders.await { it == emptyList<MediaFolder>() })
        delay(100)
        assertEquals(setOf("DCIM/A/", "DCIM/B/"), settingsStore.settings.first().knownFolders)
    }

    // --- Статус и выполнение ---

    @Test
    fun `status and running flows are exposed`() = runBlocking {
        val vm = viewModel()
        assertNull(vm.status.value)
        assertFalse(vm.isRunning.value)

        running.value = true
        assertTrue(vm.isRunning.await { it })

        val status = SyncStatus(finishedAtMillis = 42L, result = RunResult.OK, sentToPi = 2)
        statusStore.save(status)
        val loaded = vm.status.await { it != null }
        assertEquals(42L, loaded!!.finishedAtMillis)
        assertEquals(RunResult.OK, loaded.result)
        assertEquals(2, loaded.sentToPi)
    }
}
