package photosync.app

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import java.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import photosync.app.data.RoomSyncStore
import photosync.app.media.MediaAccess
import photosync.app.media.mediaAccess
import photosync.app.setup.checkTokenWith
import photosync.app.sync.driveAuthorizationRequest
import photosync.app.ui.AppRoot
import photosync.app.ui.MainViewModel
import photosync.app.ui.Screen
import photosync.core.PiClient

class MainActivity : ComponentActivity() {

    private val container by lazy { (application as PhotoSyncApp).container }

    private val viewModel: MainViewModel by viewModels {
        viewModelFactory {
            initializer {
                MainViewModel(
                    settingsStore = container.settingsStore,
                    statusStore = container.statusStore,
                    source = container.mediaSource,
                    store = { RoomSyncStore(container.database.recordDao()) },
                    running = container.scheduler.running,
                    scheduleNightly = container.scheduler::scheduleNightly,
                    syncNow = container.scheduler::syncNow,
                    probe = { url -> PiClient.probe(url, container.httpClient) },
                    checkToken = { config -> checkTokenWith(PiClient(config, container.httpClient)) },
                    clock = Clock.systemDefaultZone(),
                    io = Dispatchers.IO,
                    log = container.log,
                )
            }
        }
    }

    /** Доступ к медиафайлам; обновляется в onResume и после ответа на запрос. */
    var access by mutableStateOf(MediaAccess.NONE)
        private set

    /** Разрешена ли геолокация в снимках (ACCESS_MEDIA_LOCATION). */
    var locationGranted by mutableStateOf(false)
        private set

    /** Разрешены ли уведомления (POST_NOTIFICATIONS). */
    var notificationsGranted by mutableStateOf(false)
        private set

    /** Снято ли ограничение батареи; обновляется в onResume. */
    var batteryUnrestricted by mutableStateOf(false)
        private set

    /** Запрос разрешений на фото и видео. */
    private val mediaPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        refreshPermissions()
        if (access == MediaAccess.FULL) {
            viewModel.refreshFolders()
        }
        if (access == MediaAccess.NONE &&
            !shouldShowRequestPermissionRationale(Manifest.permission.READ_MEDIA_IMAGES)
        ) {
            // Система больше не показывает запрос: только настройки приложения.
            openAppSettings()
        }
    }

    /** Запрос POST_NOTIFICATIONS: отказ ни на что не влияет. */
    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ -> refreshPermissions() }

    /** POST_NOTIFICATIONS уже запрашивался за жизнь activity. */
    private var notificationAsked = false

    /** Результат окна входа Google. */
    private val driveAuthLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            try {
                val authResult = Identity.getAuthorizationClient(this)
                    .getAuthorizationResultFromIntent(result.data)
                if (authResult.accessToken != null) {
                    viewModel.onDriveConnected()
                } else {
                    viewModel.onDriveError()
                }
            } catch (_: ApiException) {
                viewModel.onDriveError()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
            ) {
                LaunchedEffect(Unit) {
                    viewModel.screen.first { it == Screen.STATUS }
                    askNotificationPermission()
                }
                AppRoot(
                    viewModel = viewModel,
                    access = access,
                    locationGranted = locationGranted,
                    notificationsGranted = notificationsGranted,
                    batteryUnrestricted = batteryUnrestricted,
                    thumbnails = container.thumbnails,
                    onRequestAccess = ::requestMediaAccess,
                    onOpenAppSettings = ::openAppSettings,
                    onScan = ::scanQr,
                    onOpenBatterySettings = ::openBatterySettings,
                    onConnectDrive = ::connectDrive,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
        batteryUnrestricted = getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(packageName)
        if (access == MediaAccess.FULL) {
            viewModel.refreshFolders()
        }
    }

    /** Перечитывает доступ к медиа, геометкам и уведомлениям. */
    private fun refreshPermissions() {
        access = mediaAccess(this)
        locationGranted = checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        notificationsGranted = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    /** Четыре разрешения на медиа и EXIF-геолокацию. */
    private fun requestMediaAccess() {
        mediaPermissions.launch(
            arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                Manifest.permission.ACCESS_MEDIA_LOCATION,
            ),
        )
    }

    /** Один запрос уведомлений за жизнь activity, при первом показе состояния. */
    private fun askNotificationPermission() {
        if (notificationAsked) {
            return
        }
        notificationAsked = true
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** QR: содержимое не пишется в журнал и не показывается — только в viewModel. */
    private fun scanQr() {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
        GmsBarcodeScanning.getClient(this, options)
            .startScan()
            .addOnSuccessListener { result -> result.rawValue?.let(viewModel::onQr) }
            .addOnFailureListener {
                Toast.makeText(this, R.string.scanner_unavailable, Toast.LENGTH_LONG).show()
            }
    }

    /** Вход в Google Drive: токен без окна или окно выбора аккаунта и согласия. */
    private fun connectDrive() {
        Identity.getAuthorizationClient(this)
            .authorize(driveAuthorizationRequest())
            .addOnSuccessListener { result ->
                val pending = result.pendingIntent
                if (result.hasResolution() && pending != null) {
                    driveAuthLauncher.launch(
                        IntentSenderRequest.Builder(pending.intentSender).build(),
                    )
                } else {
                    viewModel.onDriveConnected()
                }
            }
            .addOnFailureListener { viewModel.onDriveError() }
    }

    /** Настройки приложения. */
    private fun openAppSettings() {
        startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null),
            ),
        )
    }

    /** Настройки ограничения батареи; без них — настройки приложения. */
    private fun openBatterySettings() {
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            openAppSettings()
        }
    }
}

private val LightColors = lightColorScheme(
    primary = Color(0xFF00695C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2F1),
    onPrimaryContainer = Color(0xFF00201C),
    background = Color(0xFFF4F7F6),
    surface = Color.White,
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF4DB6AC),
    primaryContainer = Color(0xFF00504A),
    onPrimaryContainer = Color(0xFFE0F2F1),
)
