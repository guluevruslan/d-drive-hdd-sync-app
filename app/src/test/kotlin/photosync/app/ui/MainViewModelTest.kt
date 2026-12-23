package photosync.app.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import photosync.app.log.AppLog
import photosync.app.media.CAMERA_FOLDER
import photosync.app.media.MediaFolder
import photosync.app.settings.SettingsStore
import photosync.app.settings.TokenCipher
import photosync.app.sync.RunResult
import photosync.app.sync.SyncStatus
import photosync.app.sync.SyncStatusStore
import photosync.app.setup.SetupError
import photosync.app.setup.SetupState
import photosync.core.ItemState
import photosync.core.MediaItem
import photosync.core.MediaSource
import photosync.core.Overview
import photosync.core.PiConfig
import photosync.core.ProbeResult
import photosync.core.SyncRecord
import photosync.core.SyncSettings
import photosync.core.SyncStore

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModelTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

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

    private class FakeStore : SyncStore {
        val records = HashMap<Long, SyncRecord>()
        override fun all(): List<SyncRecord> = records.values.toList()
        override fun put(record: SyncRecord) {
            records[record.mediaId] = record
        }

        override fun delete(mediaId: Long) {
            records.remove(mediaId)
        }
    }

    private lateinit var settingsFile: File
    private lateinit var statusFile: File
    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var settingsStore: SettingsStore
    private lateinit var statusStore: SyncStatusStore
    private lateinit var clock: MutableClock
    private lateinit var source: FakeSource
    private lateinit var store: FakeStore
    private lateinit var running: MutableStateFlow<Boolean>
    private lateinit var scheduleCalls: MutableList<Boolean>
    private var syncCalls = 0
    private var probeFn: (HttpUrl) -> ProbeResult = { ProbeResult.Found(ARCHIVE_ID) }
    private var checkTokenFn: (PiConfig) -> SetupError? = { null }
    private val vms = mutableListOf<MainViewModel>()
    private var probeResult: ProbeResult = ProbeResult.Found(ARCHIVE_ID)
    private var checkTokenError: SetupError? = null

    /** Виртуальное время: все корутины и DataStore идут на общем планировщике. */
    private fun vmTest(block: suspend TestScope.() -> Unit) {
        runTest {
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            settingsFile = File.createTempFile("vm-settings", ".preferences_pb")
            statusFile = File.createTempFile("vm-status", ".preferences_pb")
            dataStoreScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
            clock = MutableClock(CLOCK_MILLIS)
            settingsStore = SettingsStore(
                dataStore = createDataStore(settingsFile),
                cipher = FakeCipher(),
                clock = clock,
            )
            statusStore = SyncStatusStore(createDataStore(statusFile))
            source = FakeSource()
            store = FakeStore()
            running = MutableStateFlow(false)
            scheduleCalls = mutableListOf()
            syncCalls = 0
            probeResult = ProbeResult.Found(ARCHIVE_ID)
            checkTokenError = null
            probeFn = { probeResult }
            checkTokenFn = { checkTokenError }
            vms.clear()
            try {
                block()
            } finally {
                vms.forEach { it.viewModelScope.cancel() }
                vms.clear()
                dataStoreScope.cancel()
                Dispatchers.resetMain()
                settingsFile.delete()
                statusFile.delete()
            }
        }
    }

    private fun createDataStore(file: File): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = dataStoreScope) { file }

    private fun TestScope.viewModel(
        io: CoroutineDispatcher = StandardTestDispatcher(testScheduler),
        log: AppLog? = null,
    ) =
        MainViewModel(
            settingsStore = settingsStore,
            statusStore = statusStore,
            source = source,
            store = { store },
            running = running,
            scheduleNightly = { scheduleCalls += it },
            syncNow = { syncCalls++ },
            probe = { url -> probeFn(url) },
            checkToken = { config -> checkTokenFn(config) },
            clock = clock,
            io = io,
            log = log,
        ).also { vms += it }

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

    private fun qr(text: String = ADDRESS, token: String = TOKEN, archiveId: String = ARCHIVE_ID): String =
        "photosync:setup?v=1&url=${URLEncoder.encode(text, "UTF-8")}&token=$token&id=$archiveId"

    // --- Первый экран ---

    @Test
    fun `first screen is setup when pi is not configured`() = vmTest {
        val vm = viewModel()
        advanceUntilIdle()

        assertEquals(Screen.SETUP, vm.screen.value)
        assertNotNull(vm.settings.value)
        assertTrue("при запуске ночная задача не перепланируется", scheduleCalls.isEmpty())
    }

    @Test
    fun `first screen is status when pi is already configured`() = vmTest {
        settingsStore.savePi(piConfig())
        advanceUntilIdle()
        val vm = viewModel()
        advanceUntilIdle()

        assertEquals(Screen.STATUS, vm.screen.value)
        assertTrue("при запуске ночная задача не перепланируется", scheduleCalls.isEmpty())
    }

    // --- Настройка ---

    @Test
    fun `successful manual setup saves pi schedules nightly once and opens status`() = vmTest {
        settingsStore.update { it.copy(requireCharging = true) }
        advanceUntilIdle()
        val vm = viewModel()
        advanceUntilIdle()

        vm.onManual(ADDRESS, TOKEN)
        advanceUntilIdle()
        val confirm = vm.setup.value as SetupState.Confirm
        assertEquals(ARCHIVE_ID, confirm.archiveId)
        assertNull("до подтверждения Pi не сохранён", settingsStore.piConfig())

        vm.onConfirm()
        advanceUntilIdle()
        assertEquals(SetupState.Done, vm.setup.value)
        assertEquals(Screen.STATUS, vm.screen.value)

        val saved = settingsStore.piConfig()
        assertNotNull(saved)
        assertEquals(ARCHIVE_ID, saved!!.archiveId)
        assertEquals(TOKEN, saved.token)
        assertEquals(1, scheduleCalls.size)
        assertEquals(true, scheduleCalls.single())
        assertFalse("токен не попадает в состояние", vm.setup.value.toString().contains(TOKEN))
    }

    @Test
    fun `successful qr setup opens status and schedules nightly`() = vmTest {
        val vm = viewModel()
        advanceUntilIdle()

        vm.onQr(qr())
        advanceUntilIdle()

        assertEquals(SetupState.Done, vm.setup.value)
        assertEquals(Screen.STATUS, vm.screen.value)
        assertEquals(ARCHIVE_ID, settingsStore.piConfig()?.archiveId)
        assertEquals(listOf(false), scheduleCalls)
        assertFalse("токен не попадает в состояние", vm.setup.value.toString().contains(TOKEN))
    }

    @Test
    fun `manual setup failure shows error and keeps input`() = vmTest {
        checkTokenError = SetupError.WRONG_TOKEN
        val vm = viewModel()
        advanceUntilIdle()

        vm.onManual(ADDRESS, TOKEN)
        advanceUntilIdle()
        assertTrue(vm.setup.value is SetupState.Confirm)

        vm.onConfirm()
        advanceUntilIdle()
        assertEquals(SetupState.Input(SetupError.WRONG_TOKEN), vm.setup.value)
        assertNull(settingsStore.piConfig())
        assertEquals(Screen.SETUP, vm.screen.value)
        assertTrue(scheduleCalls.isEmpty())
        assertFalse(vm.setup.value.toString().contains(TOKEN))
    }

    @Test
    fun `reconnect cancels unfinished old check and keeps old pi until saved`() = vmTest {
        settingsStore.savePi(piConfig(address = OLD_ADDRESS, token = OLD_TOKEN, archiveId = OLD_ARCHIVE_ID))
        advanceUntilIdle()
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(Screen.STATUS, vm.screen.value)

        vm.onManual(ADDRESS, TOKEN)
        advanceUntilIdle()
        assertTrue(vm.setup.value is SetupState.Confirm)

        // Проверка токена уже поставлена в очередь io, но ещё не выполнена.
        vm.onConfirm()
        vm.reconnect()
        advanceUntilIdle()

        assertEquals(Screen.SETUP, vm.screen.value)
        assertEquals(SetupState.Input(null), vm.setup.value)
        // Старые настройки Pi остаются до сохранения новых.
        val saved = settingsStore.piConfig()
        assertNotNull(saved)
        assertEquals(OLD_ARCHIVE_ID, saved!!.archiveId)
        assertEquals(OLD_ADDRESS.toHttpUrl(), saved.baseUrl)
        assertEquals(OLD_TOKEN, saved.token)
        assertTrue(scheduleCalls.isEmpty())
    }

    @Test
    fun `cancel returns to input only from confirm`() = vmTest {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onManual(ADDRESS, "short")
        advanceUntilIdle()
        assertTrue(vm.setup.value is SetupState.Input)
        vm.onManual(ADDRESS, TOKEN)
        advanceUntilIdle()
        assertTrue(vm.setup.value is SetupState.Confirm)

        vm.onCancel()
        advanceUntilIdle()
        assertEquals(SetupState.Input(null), vm.setup.value)
        vm.onConfirm()
        advanceUntilIdle()
        assertNull(settingsStore.piConfig())
        assertTrue(scheduleCalls.isEmpty())
    }

    // --- Переходы ---

    @Test
    fun `open and back move between screens`() = vmTest {
        val vm = viewModel()
        advanceUntilIdle()

        vm.open(Screen.SETTINGS)
        assertEquals(Screen.SETTINGS, vm.screen.value)
        assertTrue(vm.back())
        assertEquals(Screen.STATUS, vm.screen.value)

        vm.open(Screen.FOLDERS)
        assertEquals(Screen.FOLDERS, vm.screen.value)
        assertTrue(vm.back())
        assertEquals(Screen.MODE, vm.screen.value)
        assertTrue(vm.back())
        assertEquals(Screen.SETTINGS, vm.screen.value)
        assertTrue(vm.back())
        assertEquals(Screen.STATUS, vm.screen.value)

        // Pi не настроен — с SETUP назад нельзя.
        vm.reconnect()
        advanceUntilIdle()
        assertEquals(Screen.SETUP, vm.screen.value)
        assertFalse(vm.back())
        assertEquals(Screen.SETUP, vm.screen.value)
    }

    @Test
    fun `screen parent and path follow hierarchy`() {
        assertNull(Screen.STATUS.parent)
        assertNull(Screen.SETUP.parent)
        assertEquals(Screen.STATUS, Screen.PICKER.parent)
        assertEquals(Screen.STATUS, Screen.SETTINGS.parent)
        assertEquals(Screen.SETTINGS, Screen.MODE.parent)
        assertEquals(Screen.SETTINGS, Screen.CONNECTION.parent)
        assertEquals(Screen.SETTINGS, Screen.ACCESS.parent)
        assertEquals(Screen.SETTINGS, Screen.LOG.parent)
        assertEquals(Screen.MODE, Screen.FOLDERS.parent)

        assertEquals(emptyList<Screen>(), Screen.STATUS.path())
        assertEquals(emptyList<Screen>(), Screen.SETUP.path())
        assertEquals(listOf(Screen.STATUS), Screen.PICKER.path())
        assertEquals(listOf(Screen.STATUS), Screen.SETTINGS.path())
        assertEquals(listOf(Screen.STATUS, Screen.SETTINGS), Screen.MODE.path())
        assertEquals(listOf(Screen.STATUS, Screen.SETTINGS), Screen.CONNECTION.path())
        assertEquals(listOf(Screen.STATUS, Screen.SETTINGS), Screen.ACCESS.path())
        assertEquals(listOf(Screen.STATUS, Screen.SETTINGS), Screen.LOG.path())
        assertEquals(listOf(Screen.STATUS, Screen.SETTINGS, Screen.MODE), Screen.FOLDERS.path())
    }

    @Test
    fun `back walks from access through settings to status then stops`() = vmTest {
        settingsStore.savePi(piConfig())
        advanceUntilIdle()
        val vm = viewModel()
        advanceUntilIdle()

        vm.open(Screen.ACCESS)
        assertEquals(Screen.ACCESS, vm.screen.value)
        assertTrue(vm.back())
        assertEquals(Screen.SETTINGS, vm.screen.value)
        assertTrue(vm.back())
        assertEquals(Screen.STATUS, vm.screen.value)
        assertFalse(vm.back())
        assertEquals(Screen.STATUS, vm.screen.value)
    }

    @Test
    fun `open picker reloads library`() = vmTest {
        settingsStore.update { it.copy(startFromMillis = 0L) }
        advanceUntilIdle()
        source.provider = { listOf(item(1, CAMERA_FOLDER)) }
        val vm = viewModel()
        advanceUntilIdle()
        vm.refreshLibrary()
        advanceUntilIdle()
        assertEquals(listOf(1L), vm.library.value?.items?.map { it.item.id })

        source.provider = { listOf(item(2, CAMERA_FOLDER)) }
        vm.open(Screen.PICKER)
        advanceUntilIdle()

        assertEquals(Screen.PICKER, vm.screen.value)
        assertEquals(listOf(2L), vm.library.value?.items?.map { it.item.id })
    }

    @Test
    fun `back from setup works when pi is configured`() = vmTest {
        settingsStore.savePi(piConfig())
        advanceUntilIdle()
        val vm = viewModel()
        advanceUntilIdle()

        vm.reconnect()
        assertEquals(Screen.SETUP, vm.screen.value)
        assertEquals(SetupState.Input(null), vm.setup.value)
        assertTrue(vm.back())
        assertEquals(Screen.STATUS, vm.screen.value)
    }

    // --- Изменения настроек ---

    @Test
    fun `settings changes are persisted without losing rapid updates`() = vmTest {
        val vm = viewModel()
        advanceUntilIdle()

        vm.setTarget(SyncSettings.Target.DRIVE_ONLY)
        vm.setTarget(SyncSettings.Target.PI_ONLY)
        vm.setDriveAfterDays(5)
        vm.toggleFolder("DCIM/X/", true)
        vm.toggleFolder("DCIM/Y/", true)
        vm.setStartFrom(StartFrom.NewOnly)
        advanceUntilIdle()

        val s = settingsStore.settings.first()
        assertEquals(SyncSettings.Target.PI_ONLY, s.target)
        assertEquals(5, s.driveAfterDays)
        assertTrue(s.folders.containsAll(setOf(CAMERA_FOLDER, "DCIM/X/", "DCIM/Y/")))
        assertEquals(CLOCK_MILLIS, s.startFromMillis)

        vm.toggleFolder("DCIM/X/", false)
        advanceUntilIdle()
        assertEquals(setOf(CAMERA_FOLDER, "DCIM/Y/"), settingsStore.settings.first().folders)

        vm.setStartFrom(StartFrom.All)
        advanceUntilIdle()
        assertEquals(0L, settingsStore.settings.first().startFromMillis)

        vm.setStartFrom(StartFrom.Date(123_456L))
        advanceUntilIdle()
        assertEquals(123_456L, settingsStore.settings.first().startFromMillis)

        clock.millis = CLOCK_MILLIS + 1000
        vm.setStartFrom(StartFrom.NewOnly)
        advanceUntilIdle()
        assertEquals(CLOCK_MILLIS + 1000, settingsStore.settings.first().startFromMillis)
    }

    @Test
    fun `drive after days is clamped to 0 to 30`() = vmTest {
        val vm = viewModel()
        advanceUntilIdle()

        vm.setDriveAfterDays(99)
        advanceUntilIdle()
        assertEquals(30, settingsStore.settings.first().driveAfterDays)

        vm.setDriveAfterDays(-4)
        advanceUntilIdle()
        assertEquals(0, settingsStore.settings.first().driveAfterDays)
    }

    @Test
    fun `require charging is saved and reschedules nightly`() = vmTest {
        val vm = viewModel()
        advanceUntilIdle()

        vm.setRequireCharging(true)
        advanceUntilIdle()
        assertTrue(settingsStore.settings.first().requireCharging)
        assertEquals(true, vm.settings.value?.requireCharging)
        assertEquals(listOf(true), scheduleCalls)

        vm.setRequireCharging(false)
        advanceUntilIdle()
        assertFalse(settingsStore.settings.first().requireCharging)
        assertEquals(false, vm.settings.value?.requireCharging)
        assertEquals(listOf(true, false), scheduleCalls)
    }

    @Test
    fun `start sync calls syncNow`() = vmTest {
        val vm = viewModel()
        advanceUntilIdle()
        vm.startSync()
        assertEquals(1, syncCalls)
    }

    @Test
    fun `on drive connected enables drive and clears sign in flag`() = vmTest {
        settingsStore.update { it.copy(driveEnabled = false, driveNeedsSignIn = true) }
        advanceUntilIdle()
        val vm = viewModel()
        advanceUntilIdle()

        vm.onDriveConnected()
        advanceUntilIdle()

        assertTrue(settingsStore.settings.first().driveEnabled)
        assertFalse(settingsStore.settings.first().driveNeedsSignIn)
        assertTrue(vm.settings.value!!.driveEnabled)
        assertFalse(vm.settings.value!!.driveNeedsSignIn)
    }

    @Test
    fun `disconnect drive disables drive and clears sign in flag`() = vmTest {
        settingsStore.update { it.copy(driveEnabled = true, driveNeedsSignIn = true) }
        advanceUntilIdle()
        val vm = viewModel()
        advanceUntilIdle()

        vm.disconnectDrive()
        advanceUntilIdle()

        assertFalse(settingsStore.settings.first().driveEnabled)
        assertFalse(settingsStore.settings.first().driveNeedsSignIn)
        assertFalse(vm.settings.value!!.driveEnabled)
        assertFalse(vm.settings.value!!.driveNeedsSignIn)
    }

    @Test
    fun `drive error is set and cleared`() = vmTest {
        val vm = viewModel()
        advanceUntilIdle()
        assertFalse(vm.driveError.value)

        vm.onDriveError()
        assertTrue(vm.driveError.value)

        vm.clearDriveError()
        assertFalse(vm.driveError.value)
    }

    // --- Журнал ---

    @Test
    fun `set debug log changes setting and log enabled flag`() = vmTest {
        val appLog = AppLog(tempFolder.newFolder("logs"))
        val vm = viewModel(log = appLog)
        advanceUntilIdle()

        vm.setDebugLog(true)
        advanceUntilIdle()
        assertTrue(settingsStore.settings.first().debugLog)
        assertTrue(appLog.enabled)
        assertTrue(appLog.read().contains("журнал включён"))

        vm.setDebugLog(false)
        advanceUntilIdle()
        assertFalse(settingsStore.settings.first().debugLog)
        assertFalse(appLog.enabled)
    }

    @Test
    fun `clear log empties files and updates flows`() = vmTest {
        val appLog = AppLog(tempFolder.newFolder("logs"), clock)
        appLog.enabled = true
        appLog.log("Sync", "первая строка")
        appLog.log("Sync", "вторая строка")
        val vm = viewModel(log = appLog)
        advanceUntilIdle()

        vm.open(Screen.LOG)
        advanceUntilIdle()
        assertEquals(Screen.LOG, vm.screen.value)
        assertTrue(vm.logText.value.contains("вторая строка"))
        assertTrue(vm.logSize.value > 0L)

        vm.clearLog()
        advanceUntilIdle()
        assertEquals("", vm.logText.value)
        assertEquals(0L, vm.logSize.value)
        assertEquals("", appLog.read())
        assertEquals(0L, appLog.sizeBytes())
    }

    // --- Папки ---

    @Test
    fun `first refresh remembers all folders and announces nothing new`() = vmTest {
        source.provider = {
            listOf(
                item(1, CAMERA_FOLDER),
                item(2, CAMERA_FOLDER),
                item(3, "DCIM/Other/"),
            )
        }
        val vm = viewModel()
        advanceUntilIdle()

        vm.refreshFolders()
        advanceUntilIdle()
        assertEquals(
            listOf(MediaFolder(CAMERA_FOLDER, 2), MediaFolder("DCIM/Other/", 1)),
            vm.folders.value,
        )
        assertEquals(
            setOf(CAMERA_FOLDER, "DCIM/Other/"),
            settingsStore.settings.first().knownFolders,
        )
        assertEquals(emptyList<String>(), vm.newFolders.value)
    }

    @Test
    fun `new folders exclude known and selected ones and opening folders marks them known`() = vmTest {
        // Известна только камера; папка Y выбрана в настройках, но не просмотрена.
        settingsStore.update {
            it.copy(
                knownFolders = setOf(CAMERA_FOLDER),
                folders = setOf("DCIM/Y/"),
            )
        }
        advanceUntilIdle()
        source.provider = {
            listOf(
                item(1, CAMERA_FOLDER),
                item(2, "DCIM/Y/"),
                item(3, "DCIM/New/"),
            )
        }
        val vm = viewModel()
        advanceUntilIdle()

        vm.refreshFolders()
        advanceUntilIdle()
        assertEquals(listOf("DCIM/New/"), vm.newFolders.value)

        vm.open(Screen.FOLDERS)
        advanceUntilIdle()
        assertEquals(Screen.FOLDERS, vm.screen.value)
        assertEquals(
            setOf(CAMERA_FOLDER, "DCIM/New/", "DCIM/Y/"),
            settingsStore.settings.first().knownFolders,
        )
        assertEquals(emptyList<String>(), vm.newFolders.value)
    }

    @Test
    fun `refresh access errors give empty list and keep known folders`() = vmTest {
        source.provider = { listOf(item(1, "DCIM/A/"), item(2, "DCIM/B/")) }
        val vm = viewModel()
        advanceUntilIdle()

        vm.refreshFolders()
        advanceUntilIdle()
        assertEquals(
            listOf(MediaFolder("DCIM/A/", 1), MediaFolder("DCIM/B/", 1)),
            vm.folders.value,
        )
        assertEquals(
            setOf("DCIM/A/", "DCIM/B/"),
            settingsStore.settings.first().knownFolders,
        )

        // IOException: пустой список, известные папки не меняются.
        source.provider = { throw IOException("нет доступа") }
        vm.refreshFolders()
        advanceUntilIdle()
        assertEquals(emptyList<MediaFolder>(), vm.folders.value)
        assertEquals(setOf("DCIM/A/", "DCIM/B/"), settingsStore.settings.first().knownFolders)
        assertEquals(emptyList<String>(), vm.newFolders.value)

        // Успех: A известна, C новая.
        source.provider = { listOf(item(1, "DCIM/A/"), item(3, "DCIM/C/")) }
        vm.refreshFolders()
        advanceUntilIdle()
        assertEquals(listOf("DCIM/A/", "DCIM/C/"), vm.folders.value?.map { it.path })
        assertEquals(listOf("DCIM/C/"), vm.newFolders.value)

        // SecurityException: пустой список, известные папки не меняются.
        source.provider = { throw SecurityException("permission") }
        vm.refreshFolders()
        advanceUntilIdle()
        assertEquals(emptyList<MediaFolder>(), vm.folders.value)
        assertEquals(setOf("DCIM/A/", "DCIM/B/"), settingsStore.settings.first().knownFolders)
    }

    @Test
    fun `security error on first launch keeps known folders null and first success announces nothing new`() = vmTest {
        source.provider = { throw SecurityException("permission") }
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(Screen.SETUP, vm.screen.value)

        vm.refreshFolders()
        advanceUntilIdle()
        assertEquals(emptyList<MediaFolder>(), vm.folders.value)
        assertNull(settingsStore.settings.first().knownFolders)
        assertEquals(emptyList<String>(), vm.newFolders.value)

        // Открытие папок после ошибки не записывает knownFolders.
        vm.open(Screen.FOLDERS)
        advanceUntilIdle()
        assertEquals(Screen.FOLDERS, vm.screen.value)
        assertNull(settingsStore.settings.first().knownFolders)
        assertEquals(emptyList<String>(), vm.newFolders.value)

        // Первый успешный просмотр запоминает все папки и ничего не объявляет новым.
        source.provider = { listOf(item(1, CAMERA_FOLDER), item(2, "DCIM/Other/")) }
        vm.refreshFolders()
        advanceUntilIdle()
        assertEquals(
            listOf(MediaFolder(CAMERA_FOLDER, 1), MediaFolder("DCIM/Other/", 1)),
            vm.folders.value,
        )
        assertEquals(
            setOf(CAMERA_FOLDER, "DCIM/Other/"),
            settingsStore.settings.first().knownFolders,
        )
        assertEquals(emptyList<String>(), vm.newFolders.value)
    }

    // --- Статус и выполнение ---

    @Test
    fun `status and running flows are exposed`() = vmTest {
        val vm = viewModel()
        advanceUntilIdle()
        assertNull(vm.status.value)
        assertFalse(vm.isRunning.value)

        running.value = true
        advanceUntilIdle()
        assertTrue(vm.isRunning.value)

        val status = SyncStatus(finishedAtMillis = 42L, result = RunResult.OK, sentToPi = 2)
        statusStore.save(status)
        advanceUntilIdle()
        val loaded = vm.status.value
        assertNotNull(loaded)
        assertEquals(42L, loaded!!.finishedAtMillis)
        assertEquals(RunResult.OK, loaded.result)
        assertEquals(2, loaded.sentToPi)
    }

    // --- Библиотека ---

    @Test
    fun `library states sorting and overview`() = vmTest {
        settingsStore.update { it.copy(startFromMillis = 0L, folders = setOf(CAMERA_FOLDER)) }
        advanceUntilIdle()
        source.provider = {
            listOf(
                item(1, CAMERA_FOLDER).copy(takenMillis = 300L, modifiedMillis = 10L),
                item(2, CAMERA_FOLDER).copy(takenMillis = 500L, modifiedMillis = 10L, size = 200L),
                item(3, CAMERA_FOLDER).copy(modifiedMillis = 10L),
                item(4, "DCIM/Other/").copy(modifiedMillis = 10L),
            )
        }
        store.put(
            SyncRecord(
                mediaId = 1,
                size = 100,
                modifiedMillis = 10,
                firstSeenMillis = 1,
                sha256 = "a".repeat(64),
                piUploaded = true,
                driveUploaded = false,
                uploadedAtMillis = CLOCK_MILLIS - 1000,
            ),
        )
        store.put(
            SyncRecord(
                mediaId = 3,
                size = 100,
                modifiedMillis = 10,
                firstSeenMillis = 1,
                sha256 = null,
                piUploaded = false,
                driveUploaded = false,
                excluded = true,
            ),
        )
        val vm = viewModel()
        advanceUntilIdle()

        vm.refreshLibrary()
        advanceUntilIdle()

        val lib = vm.library.value
        assertNotNull(lib)
        assertEquals(listOf(2L, 1L, 4L, 3L), lib!!.items.map { it.item.id })
        assertEquals(
            listOf(ItemState.PENDING, ItemState.SENT, ItemState.OTHER, ItemState.EXCLUDED),
            lib.items.map { it.state },
        )
        assertEquals(Overview(1, 200L, 1, 0, 1, 1), lib.overview)
    }

    @Test
    fun `send selected marks forced and calls syncNow once`() = vmTest {
        settingsStore.update { it.copy(startFromMillis = 0L) }
        advanceUntilIdle()
        source.provider = { listOf(item(1, CAMERA_FOLDER)) }
        store.put(
            SyncRecord(
                mediaId = 1,
                size = 100,
                modifiedMillis = 1,
                firstSeenMillis = 1,
                sha256 = null,
                piUploaded = false,
                driveUploaded = false,
                excluded = true,
            ),
        )
        val vm = viewModel()
        advanceUntilIdle()

        vm.sendSelected(setOf(1L))
        advanceUntilIdle()

        val record = store.records[1L]
        assertNotNull(record)
        assertTrue(record!!.forced)
        assertFalse(record.excluded)
        assertEquals(1, syncCalls)
    }

    @Test
    fun `exclude and include selected toggle excluded`() = vmTest {
        settingsStore.update { it.copy(startFromMillis = 0L) }
        advanceUntilIdle()
        source.provider = { listOf(item(1, CAMERA_FOLDER)) }
        val vm = viewModel()
        advanceUntilIdle()

        vm.excludeSelected(setOf(1L))
        advanceUntilIdle()
        assertTrue(store.records[1L]!!.excluded)
        assertFalse(store.records[1L]!!.forced)

        vm.includeSelected(setOf(1L))
        advanceUntilIdle()
        assertFalse(store.records[1L]!!.excluded)
        assertEquals(0, syncCalls)
    }

    @Test
    fun `empty selected ids do nothing`() = vmTest {
        source.provider = { listOf(item(1, CAMERA_FOLDER)) }
        val vm = viewModel()
        advanceUntilIdle()

        vm.sendSelected(emptySet())
        vm.excludeSelected(emptySet())
        vm.includeSelected(emptySet())
        advanceUntilIdle()

        assertTrue(store.records.isEmpty())
        assertEquals(0, syncCalls)
    }

    @Test
    fun `is refreshing is true while library loads and false after`() = vmTest {
        val vm = viewModel()
        advanceUntilIdle()
        assertFalse(vm.isRefreshing.value)

        vm.refreshLibrary()
        assertTrue("индикатор виден до завершения загрузки", vm.isRefreshing.value)

        advanceUntilIdle()
        assertFalse(vm.isRefreshing.value)
    }

    @Test
    fun `two simultaneous refreshes keep refreshing until both finish`() = vmTest {
        val vm = viewModel()
        advanceUntilIdle()
        val values = mutableListOf<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.isRefreshing.toList(values)
        }

        vm.refreshLibrary()
        vm.refreshLibrary()
        assertTrue(vm.isRefreshing.value)

        advanceUntilIdle()
        assertFalse(vm.isRefreshing.value)
        assertEquals(listOf(false, true, false), values)
    }

    @Test
    fun `security error gives empty library`() = vmTest {
        source.provider = { throw SecurityException("permission") }
        val vm = viewModel()
        advanceUntilIdle()

        vm.refreshLibrary()
        advanceUntilIdle()

        assertEquals(Library(emptyList(), Overview(0, 0, 0, 0, 0, 0)), vm.library.value)
    }

    @Test
    fun `new status with different finished time reloads library`() = vmTest {
        statusStore.save(SyncStatus(finishedAtMillis = 1L, result = RunResult.OK))
        advanceUntilIdle()
        source.provider = { listOf(item(1, CAMERA_FOLDER)) }
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(listOf(1L), vm.library.value?.items?.map { it.item.id })

        source.provider = { listOf(item(2, CAMERA_FOLDER)) }
        statusStore.save(SyncStatus(finishedAtMillis = 2L, result = RunResult.OK))
        advanceUntilIdle()
        assertEquals(listOf(2L), vm.library.value?.items?.map { it.item.id })
    }
}
