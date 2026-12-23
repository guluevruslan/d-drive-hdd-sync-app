package photosync.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import photosync.app.R
import photosync.app.media.MediaAccess
import photosync.app.media.ThumbnailLoader

/**
 * Связка экранов: без доступа всегда первая настройка (шаг доступа),
 * иначе — текущий экран из [MainViewModel]. Состояния — из viewModel.
 */
@Composable
fun AppRoot(
    viewModel: MainViewModel,
    access: MediaAccess,
    locationGranted: Boolean,
    notificationsGranted: Boolean,
    batteryUnrestricted: Boolean,
    thumbnails: ThumbnailLoader,
    onRequestAccess: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onScan: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onConnectDrive: () -> Unit,
) {
    val settings by viewModel.settings.collectAsState()
    val status by viewModel.status.collectAsState()
    val running by viewModel.isRunning.collectAsState()
    val screen by viewModel.screen.collectAsState()
    val setup by viewModel.setup.collectAsState()
    val folders by viewModel.folders.collectAsState()
    val newFolders by viewModel.newFolders.collectAsState()
    val library by viewModel.library.collectAsState()
    val refreshing by viewModel.isRefreshing.collectAsState()
    val driveError by viewModel.driveError.collectAsState()
    val logText by viewModel.logText.collectAsState()
    val logSize by viewModel.logSize.collectAsState()
    val logRefreshing by viewModel.logRefreshing.collectAsState()

    if (access != MediaAccess.FULL) {
        SetupScreen(
            access = access,
            state = setup,
            onRequestAccess = onRequestAccess,
            onOpenAppSettings = onOpenAppSettings,
            onScan = onScan,
            onManual = viewModel::onManual,
            onConfirm = viewModel::onConfirm,
            onCancel = viewModel::onCancel,
        )
        return
    }

    val current = screen
    val path = crumbs(viewModel, current)
    val problems = listOf(locationGranted, notificationsGranted, batteryUnrestricted)
        .count { !it }

    BackHandler(
        enabled = current?.parent != null ||
            (current == Screen.SETUP && settings?.isPiConfigured == true),
    ) {
        viewModel.back()
    }

    when (current) {
        null -> Surface(modifier = Modifier.fillMaxSize()) {}

        Screen.SETUP -> SetupScreen(
            access = access,
            state = setup,
            onRequestAccess = onRequestAccess,
            onOpenAppSettings = onOpenAppSettings,
            onScan = onScan,
            onManual = viewModel::onManual,
            onConfirm = viewModel::onConfirm,
            onCancel = viewModel::onCancel,
        )

        Screen.STATUS -> StatusScreen(
            status = status,
            running = running,
            overview = library?.overview,
            settings = settings,
            batteryUnrestricted = batteryUnrestricted,
            newFolders = newFolders,
            refreshing = refreshing,
            onSyncNow = viewModel::startSync,
            onRefresh = viewModel::refreshLibrary,
            onOpen = { viewModel.open(it) },
        )

        Screen.PICKER -> PickerScreen(
            library = library,
            thumbnails = thumbnails,
            path = path,
            refreshing = refreshing,
            onRefresh = viewModel::refreshLibrary,
            onBack = { viewModel.back() },
            onSend = viewModel::sendSelected,
            onExclude = viewModel::excludeSelected,
            onInclude = viewModel::includeSelected,
        )

        Screen.FOLDERS -> FoldersScreen(
            folders = folders,
            selected = settings?.folders ?: emptySet(),
            path = path,
            onToggle = viewModel::toggleFolder,
            onBack = { viewModel.back() },
        )

        Screen.SETTINGS -> {
            val currentSettings = settings
            if (currentSettings == null) {
                Surface(modifier = Modifier.fillMaxSize()) {}
            } else {
                SettingsScreen(
                    settings = currentSettings,
                    problems = problems,
                    logSize = logSize,
                    path = path,
                    onBack = { viewModel.back() },
                    onOpen = { viewModel.open(it) },
                )
            }
        }

        Screen.MODE -> {
            val currentSettings = settings
            if (currentSettings == null) {
                Surface(modifier = Modifier.fillMaxSize()) {}
            } else {
                ModeScreen(
                    settings = currentSettings,
                    excludedCount = library?.overview?.excluded ?: 0,
                    path = path,
                    onBack = { viewModel.back() },
                    onTarget = viewModel::setTarget,
                    onDriveAfterDays = viewModel::setDriveAfterDays,
                    onRequireCharging = viewModel::setRequireCharging,
                    onStartFrom = viewModel::setStartFrom,
                    onOpenFolders = { viewModel.open(Screen.FOLDERS) },
                    onOpenPicker = { viewModel.open(Screen.PICKER) },
                )
            }
        }

        Screen.CONNECTION -> {
            val currentSettings = settings
            if (currentSettings == null) {
                Surface(modifier = Modifier.fillMaxSize()) {}
            } else {
                ConnectionScreen(
                    settings = currentSettings,
                    status = status,
                    path = path,
                    driveError = driveError,
                    onBack = { viewModel.back() },
                    onReconnect = viewModel::reconnect,
                    onConnectDrive = onConnectDrive,
                    onDisconnectDrive = viewModel::disconnectDrive,
                    onDismissDriveError = viewModel::clearDriveError,
                )
            }
        }

        Screen.ACCESS -> AccessScreen(
            access = access,
            locationGranted = locationGranted,
            notificationsGranted = notificationsGranted,
            batteryUnrestricted = batteryUnrestricted,
            path = path,
            onBack = { viewModel.back() },
            onOpenAppSettings = onOpenAppSettings,
            onOpenBatterySettings = onOpenBatterySettings,
        )

        Screen.LOG -> {
            val currentSettings = settings
            if (currentSettings == null) {
                Surface(modifier = Modifier.fillMaxSize()) {}
            } else {
                LogScreen(
                    debugLog = currentSettings.debugLog,
                    logText = logText,
                    refreshing = logRefreshing,
                    path = path,
                    onBack = { viewModel.back() },
                    onSetDebugLog = viewModel::setDebugLog,
                    onRefresh = viewModel::refreshLog,
                    onClear = viewModel::clearLog,
                )
            }
        }
    }
}

/** Хлебные крошки: предки экрана от корня, клик ведёт на соответствующий экран. */
@Composable
private fun crumbs(viewModel: MainViewModel, screen: Screen?): List<Crumb> {
    if (screen == null) return emptyList()
    return screen.path().map { target ->
        Crumb(
            label = screenTitle(target),
            onClick = { viewModel.navigate(target) },
        )
    }
}

/** Заголовок экрана для крошки. */
@Composable
private fun screenTitle(screen: Screen): String = when (screen) {
    Screen.STATUS -> stringResource(R.string.crumb_status)
    Screen.SETTINGS -> stringResource(R.string.settings_title)
    Screen.MODE -> stringResource(R.string.mode_title)
    Screen.CONNECTION -> stringResource(R.string.connection_title)
    Screen.ACCESS -> stringResource(R.string.access_title)
    Screen.LOG -> stringResource(R.string.log_title)
    Screen.FOLDERS -> stringResource(R.string.folders_title)
    Screen.PICKER -> stringResource(R.string.picker_title)
    Screen.SETUP -> stringResource(R.string.setup_input_title)
}
