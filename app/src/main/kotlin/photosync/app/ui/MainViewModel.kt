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
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import photosync.app.media.MediaFolder
import photosync.app.media.foldersOf
import photosync.app.settings.AppSettings
import photosync.app.settings.SettingsStore
import photosync.app.setup.SetupError
import photosync.app.setup.SetupFlow
import photosync.app.setup.SetupState
import photosync.app.sync.SyncStatus
import photosync.app.sync.SyncStatusStore
import photosync.core.MediaSource
import photosync.core.PiConfig
import photosync.core.ProbeResult
import photosync.core.SyncSettings

/** Экраны приложения. */
enum class Screen { SETUP, STATUS, FOLDERS, SETTINGS }

/**
 * Состояние и действия всех экранов. Без Context и Android-классов, кроме [ViewModel]:
 * всё внешнее приходит через конструктор.
 */
class MainViewModel(
    private val settingsStore: SettingsStore,
    statusStore: SyncStatusStore,
    private val source: MediaSource,
    running: Flow<Boolean>,
    private val scheduleNightly: (Boolean) -> Unit,
    private val syncNow: () -> Unit,
    private val probe: (HttpUrl) -> ProbeResult,
    private val checkToken: (PiConfig) -> SetupError?,
    private val clock: Clock,
    private val io: CoroutineDispatcher,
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

    /** Переход на экран; при открытии папок все найденные папки становятся известными. */
    fun open(target: Screen) {
        _screen.value = target
        if (target == Screen.FOLDERS) {
            val found = _folders.value?.map { it.path } ?: return
            if (found.isEmpty()) return
            viewModelScope.launch {
                settingsStore.update { s ->
                    s.copy(knownFolders = s.knownFolders.orEmpty() + found)
                }
            }
        }
    }

    /** Шаг назад; true, если экран сменился. */
    fun back(): Boolean = when (_screen.value) {
        Screen.FOLDERS, Screen.SETTINGS -> {
            _screen.value = Screen.STATUS
            true
        }

        Screen.SETUP -> if (settings.value?.isPiConfigured == true) {
            _screen.value = Screen.STATUS
            true
        } else {
            false
        }

        else -> false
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
        }
    }

    private fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            settingsStore.update(transform)
        }
    }
}
