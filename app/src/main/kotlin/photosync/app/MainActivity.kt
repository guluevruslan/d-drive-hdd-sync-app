package photosync.app

import android.Manifest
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
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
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
                )
            }
        }
    }

    /** Доступ к медиафайлам; обновляется в onResume и после ответа на запрос. */
    var access by mutableStateOf(MediaAccess.NONE)
        private set

    /** Снято ли ограничение батареи; обновляется в onResume. */
    var batteryUnrestricted by mutableStateOf(false)
        private set

    /** Запрос разрешений на фото и видео. */
    private val mediaPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        access = mediaAccess(this)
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
    ) { _ -> }

    /** POST_NOTIFICATIONS уже запрашивался за жизнь activity. */
    private var notificationAsked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme(),
            ) {
                LaunchedEffect(Unit) {
                    viewModel.screen.first { it == Screen.STATUS }
                    askNotificationPermission()
                }
                AppRoot(
                    viewModel = viewModel,
                    access = access,
                    batteryUnrestricted = batteryUnrestricted,
                    onRequestAccess = ::requestMediaAccess,
                    onOpenAppSettings = ::openAppSettings,
                    onScan = ::scanQr,
                    onOpenBatterySettings = ::openBatterySettings,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        access = mediaAccess(this)
        batteryUnrestricted = getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(packageName)
        if (access == MediaAccess.FULL) {
            viewModel.refreshFolders()
        }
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
