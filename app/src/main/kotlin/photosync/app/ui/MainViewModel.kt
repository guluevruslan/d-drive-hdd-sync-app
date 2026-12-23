package photosync.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import photosync.app.log.AppLog
import photosync.app.media.MediaFolder
import photosync.app.media.foldersOf
import photosync.app.settings.AppSettings
import photosync.app.settings.SettingsStore
import photosync.app.setup.SetupError
import photosync.app.setup.SetupFlow
import photosync.app.setup.SetupState
import photosync.app.sync.SyncStatus
import photosync.app.sync.SyncStatusStore
import photosync.core.ItemState
import photosync.core.Mark
import photosync.core.MediaItem
import photosync.core.MediaSource
import photosync.core.Overview
import photosync.core.PiConfig
import photosync.core.ProbeResult
import photosync.core.SyncPlanner
import photosync.core.SyncSettings
import photosync.core.SyncStore

/** Экраны приложения. */
enum class Screen { SETUP, STATUS, PICKER, SETTINGS, MODE, CONNECTION, ACCESS, LOG, FOLDERS }

/** Родительский экран в иерархии навигации; null — корень. */
val Screen.parent: Screen?
    get() = when (this) {
        Screen.PICKER, Screen.SETTINGS -> Screen.STATUS
        Screen.MODE, Screen.CONNECTION, Screen.ACCESS, Screen.LOG -> Screen.SETTINGS
        Screen.FOLDERS -> Screen.MODE
        Screen.STATUS, Screen.SETUP -> null
    }

/** Предки экрана от корня, без самого экрана: MODE → [STATUS, SETTINGS]. */
fun Screen.path(): List<Screen> {
    val result = mutableListOf<Screen>()
    var current = parent
    while (current != null) {
        result.add(0, current)
        current = current.parent
    }
    return result
}

/** Файл библиотеки и его состояние. */
data class LibraryItem(val item: MediaItem, val state: ItemState)

/** Библиотека файлов и сводка по ней. */
data class Library(val items: List<LibraryItem>, val overview: Overview)

/**
 * Состояние и действия всех экранов. Без Context и Android-классов, кроме [ViewModel]:
 * всё внешнее приходит через конструктор.
 */
class MainViewModel(
    private val settingsStore: SettingsStore,
    statusStore: SyncStatusStore,
    private val source: MediaSource,
    private val store: () -> SyncStore,
    running: Flow<Boolean>,
    private val scheduleNightly: (Boolean) -> Unit,
    private val syncNow: () -> Unit,
    private val probe: (HttpUrl) -> ProbeResult,
    private val checkToken: (PiConfig) -> SetupError?,
    private val clock: Clock,
    private val io: CoroutineDispatcher,
    private val log: AppLog? = null,
) : ViewModel() {

    /** null — настройки ещё читаются. */
    val settings: StateFlow<AppSettings?> = settingsStore.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val status: StateFlow<SyncStatus?> = statusStore.status
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val isRunning: StateFlow<Boolean> = running
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _screen = MutableStateFlow<Screen?>(null)
    val screen: StateFlow<Screen?> = _screen.asStateFlow()

    private val _setup = MutableStateFlow<SetupState>(SetupState.Input(null))
    val setup: StateFlow<SetupState> = _setup.asStateFlow()

    private val _folders = MutableStateFlow<List<MediaFolder>?>(null)
    val folders: StateFlow<List<MediaFolder>?> = _folders.asStateFlow()

    private val _library = MutableStateFlow<Library?>(null)
    val library: StateFlow<Library?> = _library.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()
    private var activeRefreshes = 0

    private val _driveError = MutableStateFlow(false)
    val driveError: StateFlow<Boolean> = _driveError.asStateFlow()

    private val _logText = MutableStateFlow("")
    val logText: StateFlow<String> = _logText.asStateFlow()

    private val _logSize = MutableStateFlow(0L)
    val logSize: StateFlow<Long> = _logSize.asStateFlow()

    private val _logRefreshing = MutableStateFlow(false)
    val logRefreshing: StateFlow<Boolean> = _logRefreshing.asStateFlow()

    private val markMutex = Mutex()

    val newFolders: StateFlow<List<String>> = combine(_folders, settings) { found, s ->
        val known = s?.knownFolders
        if (found == null || s == null || known == null) {
            emptyList()
        } else {
            found.map { it.path }.filter { it !in known && it !in s.folders }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private lateinit var flowScope: CoroutineScope
    private lateinit var flow: SetupFlow

    init {
        viewModelScope.launch {
            val initial = settings.filterNotNull().first()
            if (_screen.value == null) {
                _screen.value = if (initial.isPiConfigured) Screen.STATUS else Screen.SETUP
            }
        }
        startFlow()
        viewModelScope.launch {
            status.filterNotNull()
                .map { it.finishedAtMillis }
                .distinctUntilChanged()
                .collect { refreshLibrary() }
        }
    }

    private fun newFlowScope(): CoroutineScope = CoroutineScope(
        viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[Job])
    )

    private fun createFlow(): SetupFlow = SetupFlow(
        probe = probe,
        checkToken = checkToken,
        savePi = settingsStore::savePi,
        io = io,
    )

    /** Подключает текущий [SetupFlow] к состоянию экрана; прошлые проверки отменяются. */
    private fun startFlow() {
        if (::flowScope.isInitialized) flowScope.cancel()
        flowScope = newFlowScope()
        val current = createFlow()
        flow = current
        _setup.value = SetupState.Input(null)
        var doneHandled = false
        flowScope.launch {
            current.state.collect { state ->
                _setup.value = state
                if (state is SetupState.Done && !doneHandled) {
                    doneHandled = true
                    val requireCharging = settingsStore.settings.first().requireCharging
                    scheduleNightly(requireCharging)
                    _screen.value = Screen.STATUS
                }
            }
        }
    }

    fun onQr(text: String) {
        flowScope.launch { flow.onQr(text) }
    }

    fun onManual(address: String, token: String) {
        flowScope.launch { flow.onManual(address, token) }
    }

    fun onConfirm() {
        flowScope.launch { flow.confirm() }
    }

    fun onCancel() {
        flow.cancel()
    }

    /** Новая настройка Pi: старые настройки и проверки забываются только после сохранения новых. */
    fun reconnect() {
        _screen.value = Screen.SETUP
        startFlow()
    }

    /**
     * Переход на экран; при открытии папок все найденные папки становятся известными,
     * при открытии выбора фото и главной перечитывается библиотека.
     */
    fun open(target: Screen) {
        _screen.value = target
        if (target == Screen.FOLDERS) {
            val found = _folders.value?.map { it.path }.orEmpty()
            if (found.isNotEmpty()) {
                viewModelScope.launch {
                    settingsStore.update { s ->
                        s.copy(knownFolders = s.knownFolders.orEmpty() + found)
                    }
                }
            }
        }
        if (target == Screen.PICKER || target == Screen.STATUS) {
            refreshLibrary()
        }
        if (target == Screen.LOG) {
            refreshLog()
        }
    }

    /** Переход по хлебной крошке. */
    fun navigate(target: Screen) = open(target)

    /** Шаг назад; true, если экран сменился. */
    fun back(): Boolean {
        val current = _screen.value
        val parent = current?.parent
        if (parent != null) {
            _screen.value = parent
            return true
        }
        if (current == Screen.SETUP && settings.value?.isPiConfigured == true) {
            _screen.value = Screen.STATUS
            return true
        }
        return false
    }

    fun setTarget(target: SyncSettings.Target) {
        updateSettings { it.copy(target = target) }
    }

    fun setDriveAfterDays(days: Int) {
        val clamped = days.coerceIn(0, 30)
        updateSettings { it.copy(driveAfterDays = clamped) }
    }

    fun setRequireCharging(on: Boolean) {
        viewModelScope.launch {
            settingsStore.update { it.copy(requireCharging = on) }
            scheduleNightly(on)
        }
    }

    fun setStartFrom(startFrom: StartFrom) {
        val millis = when (startFrom) {
            StartFrom.NewOnly -> clock.millis()
            StartFrom.All -> 0L
            is StartFrom.Date -> startFrom.millis
        }
        updateSettings { it.copy(startFromMillis = millis) }
    }

    fun toggleFolder(path: String, on: Boolean) {
        updateSettings { s ->
            s.copy(folders = if (on) s.folders + path else s.folders - path)
        }
    }

    fun startSync() {
        syncNow()
    }

    /** Вход в Google Drive получен: Drive включён, повторный вход не нужен. */
    fun onDriveConnected() {
        updateSettings { it.copy(driveEnabled = true, driveNeedsSignIn = false) }
    }

    /** Drive отключён пользователем. */
    fun disconnectDrive() {
        updateSettings { it.copy(driveEnabled = false, driveNeedsSignIn = false) }
    }

    /** Не удалось войти в Google: показать диалог. */
    fun onDriveError() {
        _driveError.value = true
    }

    /** Закрыть диалог ошибки входа. */
    fun clearDriveError() {
        _driveError.value = false
    }

    /** Включает или выключает журнал отладки и сохраняет настройку. */
    fun setDebugLog(on: Boolean) {
        val appLog = log
        if (appLog != null) {
            appLog.enabled = on
            if (on) appLog.log("App", "журнал включён")
        }
        updateSettings { it.copy(debugLog = on) }
        refreshLog()
    }

    /** Перечитывает журнал на [io]: последние [MAX_LOG_CHARS] символов и размер файлов. */
    fun refreshLog() {
        val appLog = log
        if (appLog == null) {
            _logText.value = ""
            _logSize.value = 0L
            return
        }
        viewModelScope.launch {
            _logRefreshing.value = true
            try {
                val (text, size) = withContext(io) {
                    val full = appLog.read()
                    val tail = if (full.length > MAX_LOG_CHARS) {
                        full.takeLast(MAX_LOG_CHARS)
                    } else {
                        full
                    }
                    tail to appLog.sizeBytes()
                }
                _logText.value = text
                _logSize.value = size
            } finally {
                _logRefreshing.value = false
            }
        }
    }

    /** Очищает журнал и обновляет его состояние. */
    fun clearLog() {
        val appLog = log
        if (appLog == null) {
            _logText.value = ""
            _logSize.value = 0L
            return
        }
        viewModelScope.launch {
            withContext(io) { appLog.clear() }
            refreshLog()
        }
    }

    /**
     * Перечитывает папки через [MediaSource.list] на [io]. Нет доступа или ошибка чтения —
     * пустой список, knownFolders не меняются. Первый успешный просмотр запоминает все папки.
     */
    fun refreshFolders() {
        viewModelScope.launch {
            val found = try {
                withContext(io) { foldersOf(source.list()) }
            } catch (_: SecurityException) {
                null
            } catch (_: IOException) {
                null
            }
            if (found == null) {
                _folders.value = emptyList()
                return@launch
            }
            _folders.value = found
            val paths = found.map { it.path }.toSet()
            settingsStore.update { s ->
                if (s.knownFolders == null) s.copy(knownFolders = paths) else s
            }
            refreshLibrary()
        }
    }

    /**
     * Перечитывает файлы и записи и обновляет [library]. Нет доступа или ошибка чтения —
     * пустая библиотека.
     */
    fun refreshLibrary() {
        viewModelScope.launch {
            activeRefreshes++
            _isRefreshing.value = true
            try {
                val settings = settingsStore.settings.first()
                val syncSettings = settings.toSyncSettings()
                    ?: SyncSettings(
                        settings.target,
                        settings.driveAfterDays,
                        settings.folders,
                        Long.MAX_VALUE,
                    )
                val loaded = try {
                    withContext(io) {
                        val items = source.list()
                        val records = store().all()
                        val recordById = records.associateBy { it.mediaId }
                        val libraryItems = items
                            .map { LibraryItem(it, SyncPlanner.state(it, recordById[it.id], syncSettings)) }
                            .sortedWith(
                                compareByDescending<LibraryItem> { it.item.bestTimeMillis }
                                    .thenByDescending { it.item.id },
                            )
                        Library(
                            libraryItems,
                            SyncPlanner.overview(items, records, syncSettings, clock.millis()),
                        )
                    }
                } catch (_: SecurityException) {
                    Library(emptyList(), Overview(0, 0, 0, 0, 0, 0))
                } catch (_: IOException) {
                    Library(emptyList(), Overview(0, 0, 0, 0, 0, 0))
                }
                _library.value = loaded
            } finally {
                activeRefreshes--
                _isRefreshing.value = activeRefreshes > 0
            }
        }
    }

    fun sendSelected(ids: Set<Long>) {
        applyMark(ids, Mark.SEND) { syncNow() }
    }

    fun excludeSelected(ids: Set<Long>) {
        applyMark(ids, Mark.EXCLUDE)
    }

    fun includeSelected(ids: Set<Long>) {
        applyMark(ids, Mark.INCLUDE)
    }

    /** Пометки идут по очереди через [markMutex]; ошибка доступа молча ничего не меняет. */
    private fun applyMark(ids: Set<Long>, mark: Mark, afterWrite: () -> Unit = {}) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            try {
                markMutex.withLock {
                    withContext(io) {
                        val items = source.list()
                        val records = store().all()
                        val changed = SyncPlanner.mark(items, records, ids, mark, clock.millis())
                        val target = store()
                        for (record in changed) target.put(record)
                    }
                }
            } catch (_: SecurityException) {
                return@launch
            } catch (_: IOException) {
                return@launch
            }
            refreshLibrary()
            afterWrite()
        }
    }

    private fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            settingsStore.update(transform)
        }
    }

    private companion object {
        /** Сколько последних символов журнала показывать на экране. */
        const val MAX_LOG_CHARS = 200_000
    }
}
