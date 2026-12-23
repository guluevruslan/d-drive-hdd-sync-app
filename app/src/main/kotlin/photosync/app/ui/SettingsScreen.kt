package photosync.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import photosync.app.R
import photosync.app.settings.AppSettings
import photosync.core.SyncSettings

/**
 * Хаб настроек: три карточки-строки со сводками и переходами на разделы.
 * Всё состояние приходит параметрами, изменения — через колбэки.
 */
@Composable
fun SettingsScreen(
    settings: AppSettings,
    problems: Int,
    logSize: Long,
    path: List<Crumb>,
    onBack: () -> Unit,
    onOpen: (Screen) -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            ScreenHeader(
                title = stringResource(R.string.settings_title),
                path = path,
                onBack = onBack,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HubCard(
                icon = R.drawable.ic_mode,
                title = stringResource(R.string.settings_hub_mode),
                onClick = { onOpen(Screen.MODE) },
            ) {
                Text(
                    text = modeSummary(settings),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HubCard(
                icon = R.drawable.ic_server,
                title = stringResource(R.string.settings_hub_connection),
                onClick = { onOpen(Screen.CONNECTION) },
            ) {
                val pi = if (settings.isPiConfigured) {
                    stringResource(R.string.settings_summary_pi_connected)
                } else {
                    stringResource(R.string.settings_summary_pi_missing)
                }
                val drive = when {
                    !settings.driveEnabled ->
                        stringResource(R.string.settings_summary_drive_disconnected)
                    settings.driveNeedsSignIn ->
                        stringResource(R.string.settings_summary_drive_need_signin)
                    else -> stringResource(R.string.settings_summary_drive_connected)
                }
                Text(
                    text = pi + drive,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HubCard(
                icon = R.drawable.ic_shield,
                title = stringResource(R.string.settings_hub_access),
                onClick = { onOpen(Screen.ACCESS) },
            ) {
                if (problems == 0) {
                    Text(
                        text = stringResource(R.string.settings_summary_access_ok),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0xFFFFF4E0),
                        contentColor = Color(0xFF6B4100),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_summary_access_problems, problems),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            HubCard(
                icon = R.drawable.ic_sync,
                title = stringResource(R.string.settings_hub_log),
                onClick = { onOpen(Screen.LOG) },
            ) {
                val summary = if (settings.debugLog) {
                    stringResource(R.string.settings_summary_log_debug, formatLogSize(logSize))
                } else {
                    stringResource(R.string.settings_summary_log_off)
                }
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Размер журнала для сводки: байты, килобайты или мегабайты. */
private fun formatLogSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes Б"
    bytes < 1024L * 1024 -> "${bytes / 1024} КБ"
    else -> "${bytes / (1024L * 1024)} МБ"
}

/** Сводка по режиму отправки: цель, срок для Drive и зарядка. */
@Composable
private fun modeSummary(settings: AppSettings): String {
    val target = when (settings.target) {
        SyncSettings.Target.AUTO -> stringResource(R.string.settings_summary_target_auto)
        SyncSettings.Target.PI_ONLY -> stringResource(R.string.settings_summary_target_pi)
        SyncSettings.Target.DRIVE_ONLY -> stringResource(R.string.settings_summary_target_drive)
    }
    var summary = target
    if (settings.target == SyncSettings.Target.AUTO) {
        summary += stringResource(R.string.settings_summary_drive_days, settings.driveAfterDays)
    }
    if (settings.requireCharging) {
        summary += stringResource(R.string.settings_summary_charging)
    }
    return summary
}

/** Карточка-строка хаба: иконка в квадрате, заголовок со сводкой, стрелка справа. */
@Composable
private fun HubCard(
    icon: Int,
    title: String,
    onClick: () -> Unit,
    summary: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(24.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                )
                summary()
            }
            Icon(
                painter = painterResource(R.drawable.ic_chevron),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
