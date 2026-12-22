package photosync.app.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import photosync.app.R
import photosync.app.settings.AppSettings
import photosync.app.sync.SyncStatus
import photosync.core.PingResult

/**
 * Экран «Подключение»: состояние Pi и Google Drive.
 * Всё состояние приходит параметрами, действия — через колбэки.
 */
@Composable
fun ConnectionScreen(
    settings: AppSettings,
    status: SyncStatus?,
    path: List<Crumb>,
    driveError: Boolean,
    onBack: () -> Unit,
    onReconnect: () -> Unit,
    onConnectDrive: () -> Unit,
    onDisconnectDrive: () -> Unit,
    onDismissDriveError: () -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            ScreenHeader(
                title = stringResource(R.string.connection_title),
                path = path,
                onBack = onBack,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ConnectionCard {
                val ping = status?.ping
                val badgeText = when (ping) {
                    null -> stringResource(R.string.connection_status_not_checked)
                    PingResult.HOME -> stringResource(R.string.connection_status_connected)
                    else -> stringResource(R.string.connection_status_no_link)
                }
                val badgeColors = when (ping) {
                    PingResult.HOME -> Color(0xFFE8F5E9) to Color(0xFF1B5E20)
                    else -> Color(0xFFEEEEEE) to Color(0xFF616161)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.connection_pi_title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Badge(
                        text = badgeText,
                        background = badgeColors.first,
                        color = badgeColors.second,
                    )
                }

                val none = stringResource(R.string.connection_none)
                InfoRow(
                    label = stringResource(R.string.connection_addr),
                    value = settings.piUrl ?: none,
                )
                InfoRow(
                    label = stringResource(R.string.connection_archive),
                    value = settings.archiveId?.let {
                        stringResource(R.string.connection_archive_short, it.takeLast(4))
                    } ?: none,
                )
                InfoRow(
                    label = stringResource(R.string.connection_token),
                    value = stringResource(R.string.connection_token_saved),
                )
                InfoRow(
                    label = stringResource(R.string.connection_last_reply),
                    value = if (status != null && ping == PingResult.HOME) {
                        DateUtils.getRelativeTimeSpanString(status.finishedAtMillis).toString()
                    } else {
                        none
                    },
                )

                Button(
                    onClick = onReconnect,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Text(stringResource(R.string.connection_reconnect))
                }
            }

            ConnectionCard {
                val needsSignIn = settings.driveEnabled && settings.driveNeedsSignIn
                val badgeText: String
                val badgeColors: Pair<Color, Color>
                val driveText: String
                when {
                    !settings.driveEnabled -> {
                        badgeText = stringResource(R.string.connection_drive_disconnected)
                        badgeColors = Color(0xFFEEEEEE) to Color(0xFF616161)
                        driveText = stringResource(R.string.connection_drive_text)
                    }
                    needsSignIn -> {
                        badgeText = stringResource(R.string.connection_drive_need_signin)
                        badgeColors = Color(0xFFFFF4E0) to Color(0xFF6B4100)
                        driveText = stringResource(R.string.connection_drive_text_signin)
                    }
                    else -> {
                        badgeText = stringResource(R.string.connection_status_connected)
                        badgeColors = Color(0xFFE8F5E9) to Color(0xFF1B5E20)
                        driveText = stringResource(R.string.connection_drive_text_connected)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.connection_drive_title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Badge(
                        text = badgeText,
                        background = badgeColors.first,
                        color = badgeColors.second,
                    )
                }
                Text(
                    text = driveText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                when {
                    !settings.driveEnabled || needsSignIn -> Button(
                        onClick = onConnectDrive,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    ) {
                        Text(
                            stringResource(
                                if (needsSignIn) {
                                    R.string.connection_drive_signin_again
                                } else {
                                    R.string.connection_drive_signin
                                },
                            ),
                        )
                    }

                    else -> OutlinedButton(
                        onClick = onDisconnectDrive,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    ) {
                        Text(stringResource(R.string.connection_drive_disconnect))
                    }
                }
            }
        }
    }

    if (driveError) {
        AlertDialog(
            onDismissRequest = onDismissDriveError,
            title = { Text(stringResource(R.string.connection_drive_error_title)) },
            text = { Text(stringResource(R.string.connection_drive_error_text)) },
            confirmButton = {
                Button(onClick = onDismissDriveError) {
                    Text(stringResource(R.string.connection_drive_error_ok))
                }
            },
        )
    }
}

/** Карточка раздела. */
@Composable
private fun ConnectionCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

/** Строка «подпись — значение». */
@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** Плашка состояния. */
@Composable
private fun Badge(text: String, background: Color, color: Color) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = background,
        contentColor = color,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}
