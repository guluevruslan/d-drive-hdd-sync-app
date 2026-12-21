package photosync.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import photosync.app.media.MediaAccess

/**
 * Связка экранов: без доступа всегда первая настройка (шаг доступа),
 * иначе — текущий экран из [MainViewModel]. Состояния — из viewModel.
 */
@Composable
fun AppRoot(
    viewModel: MainViewModel,
    access: MediaAccess,
    batteryUnrestricted: Boolean,
    onRequestAccess: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onScan: () -> Unit,
    onOpenBatterySettings: () -> Unit,
) {
    val settings by viewModel.settings.collectAsState()
    val status by viewModel.status.collectAsState()
    val running by viewModel.isRunning.collectAsState()
    val screen by viewModel.screen.collectAsState()
    val setup by viewModel.setup.collectAsState()
    val folders by viewModel.folders.collectAsState()
    val newFolders by viewModel.newFolders.collectAsState()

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
    BackHandler(
        enabled = current == Screen.FOLDERS ||
            current == Screen.SETTINGS ||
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
            batteryUnrestricted = batteryUnrestricted,
            newFolders = newFolders,
            onSyncNow = viewModel::startSync,
            onOpenFolders = { viewModel.open(Screen.FOLDERS) },
            onOpenSettings = { viewModel.open(Screen.SETTINGS) },
            onOpenBatterySettings = onOpenBatterySettings,
        )

        Screen.FOLDERS -> FoldersScreen(
            folders = folders,
            selected = settings?.folders ?: emptySet(),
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
                    onTarget = viewModel::setTarget,
                    onDriveAfterDays = viewModel::setDriveAfterDays,
                    onRequireCharging = viewModel::setRequireCharging,
                    onStartFrom = viewModel::setStartFrom,
                    onOpenFolders = { viewModel.open(Screen.FOLDERS) },
                    onReconnect = viewModel::reconnect,
                    onBack = { viewModel.back() },
                )
            }
        }
    }
}
