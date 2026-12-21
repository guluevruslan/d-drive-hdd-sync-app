package photosync.app.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import photosync.app.R
import photosync.app.sync.RunResult
import photosync.app.sync.SyncStatus
import photosync.core.PingResult
import photosync.core.StopReason

/**
 * Экран состояния синхронизации. Всё состояние приходит параметрами,
 * здесь нет ни ViewModel, ни запросов разрешений, ни навигации.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatusScreen(
    status: SyncStatus?,
    running: Boolean,
    batteryUnrestricted: Boolean,
    newFolders: List<String>,
    onSyncNow: () -> Unit,
    onOpenFolders: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.status_title)) },
                actions = {
                    TextButton(onClick = onOpenSettings) {
                        Text(stringResource(R.string.status_open_settings))
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = mainLine(status, running),
                style = MaterialTheme.typography.headlineSmall,
            )
            if (running) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            Button(onClick = onSyncNow, enabled = !running) {
                Text(stringResource(R.string.status_sync_now))
            }

            val stop = status?.stop
            val ping = status?.ping
            val reason: String? = when {
                stop != null -> stopReasonText(stop)
                ping != null -> pingReasonText(ping)
                else -> null
            }
            if (reason != null) {
                Text(text = reason, style = MaterialTheme.typography.bodyMedium)
            }

            if (status != null) {
                HorizontalDivider()
                if (status.finishedAtMillis > 0) {
                    Text(
                        text = stringResource(
                            R.string.status_last_run,
                            DateUtils.getRelativeTimeSpanString(status.finishedAtMillis).toString(),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                val lastSuccess = status.lastSuccessMillis
                if (lastSuccess != null && lastSuccess > 0) {
                    Text(
                        text = stringResource(
                            R.string.status_last_success,
                            DateUtils.getRelativeTimeSpanString(lastSuccess).toString(),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    Text(
                        text = stringResource(R.string.status_last_success_never),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Text(
                    text = pluralStringResource(
                        R.plurals.status_count_pi,
                        status.sentToPi,
                        status.sentToPi,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = pluralStringResource(
                        R.plurals.status_count_drive,
                        status.sentToDrive,
                        status.sentToDrive,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = pluralStringResource(
                        R.plurals.status_count_failed,
                        status.failed,
                        status.failed,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            if (!batteryUnrestricted) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.status_battery_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(R.string.status_battery_text),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Button(onClick = onOpenBatterySettings) {
                            Text(stringResource(R.string.status_battery_open))
                        }
                    }
                }
            }

            if (newFolders.isNotEmpty()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.status_new_folders_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(R.string.status_new_folders_text),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        newFolders.forEach { path ->
                            Text(text = path, style = MaterialTheme.typography.bodyMedium)
                        }
                        Button(onClick = onOpenFolders) {
                            Text(stringResource(R.string.status_choose_folders))
                        }
                    }
                }
            }

            Text(
                text = stringResource(R.string.status_battery_hint),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** Главная строка экрана. */
@Composable
private fun mainLine(status: SyncStatus?, running: Boolean): String = when {
    running -> stringResource(R.string.status_running)
    status == null -> stringResource(R.string.status_never)
    else -> when (status.result) {
        RunResult.OK ->
            if (status.waiting > 0) {
                pluralStringResource(R.plurals.status_left, status.waiting, status.waiting)
            } else {
                stringResource(R.string.status_all_sent)
            }
        RunResult.NOT_CONFIGURED -> stringResource(R.string.status_need_setup)
        RunResult.NO_MEDIA_ACCESS -> stringResource(R.string.status_no_photo_access)
        RunResult.MEDIA_UNAVAILABLE -> stringResource(R.string.status_error)
        RunResult.FAILED -> stringResource(R.string.status_error)
    }
}

/** Понятная причина остановки; null — причины нет. */
@Composable
private fun stopReasonText(stop: StopReason): String = when (stop) {
    StopReason.CANCELLED -> stringResource(R.string.status_reason_cancelled)
    StopReason.UNAUTHORIZED -> stringResource(R.string.status_reason_unauthorized)
    StopReason.ARCHIVE_UNAVAILABLE -> stringResource(R.string.status_reason_archive_unavailable)
    StopReason.NO_SPACE -> stringResource(R.string.status_reason_no_space)
    StopReason.CONNECTION -> stringResource(R.string.status_reason_connection)
    StopReason.CLOUD -> stringResource(R.string.status_reason_cloud)
}

/** Понятная причина по пингу; HOME — дома, отдельной причины нет. */
@Composable
private fun pingReasonText(ping: PingResult): String? = when (ping) {
    PingResult.HOME -> null
    PingResult.UNAVAILABLE -> stringResource(R.string.status_reason_archive_unavailable)
    PingResult.FOREIGN -> stringResource(R.string.status_reason_foreign)
    PingResult.UNREACHABLE -> stringResource(R.string.status_reason_unreachable)
}
