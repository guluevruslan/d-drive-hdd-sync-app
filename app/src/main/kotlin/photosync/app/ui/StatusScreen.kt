package photosync.app.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import photosync.app.R
import photosync.app.settings.AppSettings
import photosync.app.sync.RunResult
import photosync.app.sync.SyncStatus
import photosync.core.Overview
import photosync.core.PingResult
import photosync.core.StopReason
import photosync.core.SyncSettings

private val DotGreen = Color(0xFF2E7D32)
private val DotAmber = Color(0xFFF9A825)
private val DotGray = Color(0xFF9E9E9E)
private val WarnBackground = Color(0xFFFFF4E0)
private val WarnContent = Color(0xFF6B4100)

/**
 * Главный экран: ждут отправки, режим, последняя отправка, статистика и предупреждения.
 * Всё состояние приходит параметрами, здесь нет ни ViewModel, ни навигации.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatusScreen(
    status: SyncStatus?,
    running: Boolean,
    overview: Overview?,
    settings: AppSettings?,
    batteryUnrestricted: Boolean,
    newFolders: List<String>,
    refreshing: Boolean,
    onSyncNow: () -> Unit,
    onRefresh: () -> Unit,
    onOpen: (Screen) -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            ScreenHeader(
                title = stringResource(R.string.status_app_title),
                path = emptyList(),
                onBack = null,
                actions = {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable { onOpen(Screen.SETTINGS) },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(R.drawable.ic_settings),
                                contentDescription = stringResource(R.string.status_open_settings),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PendingCard(
                    overview = overview,
                    settings = settings,
                    running = running,
                    onSyncNow = onSyncNow,
                    onOpen = onOpen,
                )

                LastRunCard(status = status)

                StatsCard(
                    overview = overview,
                    status = status,
                    onOpen = onOpen,
                )

                if (settings?.let { it.driveEnabled && it.driveNeedsSignIn } == true) {
                    WarningCard(
                        onClick = { onOpen(Screen.CONNECTION) },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.status_drive_warning),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                painter = painterResource(R.drawable.ic_chevron),
                                contentDescription = null,
                                tint = WarnContent,
                            )
                        }
                    }
                }

                if (!batteryUnrestricted) {
                    WarningCard(
                        onClick = { onOpen(Screen.ACCESS) },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.status_battery_warning),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                painter = painterResource(R.drawable.ic_chevron),
                                contentDescription = null,
                                tint = WarnContent,
                            )
                        }
                    }
                }

                if (newFolders.isNotEmpty()) {
                    WarningCard {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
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
                            Button(
                                onClick = { onOpen(Screen.FOLDERS) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                            ) {
                                Text(stringResource(R.string.status_choose_folders))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Главная карточка: сколько ждёт, режим, прогресс и две кнопки. */
@Composable
private fun PendingCard(
    overview: Overview?,
    settings: AppSettings?,
    running: Boolean,
    onSyncNow: () -> Unit,
    onOpen: (Screen) -> Unit,
) {
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val primary = MaterialTheme.colorScheme.primary
    val context = LocalContext.current
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = primary,
        contentColor = onPrimary,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.status_pending_title),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = overview?.pendingCount?.toString()
                    ?: stringResource(R.string.status_pending_unknown),
                style = MaterialTheme.typography.displayMedium,
                fontWeight = FontWeight.Bold,
            )
            if (overview != null) {
                Text(
                    text = stringResource(
                        R.string.status_pending_summary,
                        Formatter.formatShortFileSize(context, overview.pendingBytes),
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }

            Surface(
                shape = RoundedCornerShape(999.dp),
                color = onPrimary.copy(alpha = 0.16f),
                contentColor = onPrimary,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { onOpen(Screen.MODE) },
            ) {
                Text(
                    text = modeText(settings),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }

            if (running) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = onPrimary,
                    trackColor = onPrimary.copy(alpha = 0.24f),
                )
                Text(
                    text = stringResource(R.string.status_running),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = onSyncNow,
                    enabled = !running,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = onPrimary,
                        contentColor = primary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                ) {
                    Text(
                        text = stringResource(R.string.status_sync_now),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = { onOpen(Screen.PICKER) },
                    border = BorderStroke(1.dp, onPrimary),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = onPrimary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                ) {
                    Text(
                        text = stringResource(R.string.status_pick),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Текст плашки режима. */
@Composable
private fun modeText(settings: AppSettings?): String = when (settings?.target) {
    SyncSettings.Target.PI_ONLY -> stringResource(R.string.status_mode_pi)
    SyncSettings.Target.DRIVE_ONLY -> stringResource(R.string.status_mode_drive)
    SyncSettings.Target.AUTO, null -> stringResource(
        R.string.status_mode_auto,
        settings?.driveAfterDays ?: 1,
    )
}

/** Карточка последней отправки: цветной кружок, время, причина и когда следующая. */
@Composable
private fun LastRunCard(status: SyncStatus?) {
    val dotColor = when {
        status == null -> DotGray
        status.result == RunResult.OK && status.stop == null -> DotGreen
        else -> DotAmber
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 5.dp)
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (status != null && status.finishedAtMillis > 0) {
                    Text(
                        text = stringResource(
                            R.string.status_last_run,
                            DateUtils.getRelativeTimeSpanString(status.finishedAtMillis).toString(),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                val stop = status?.stop
                val ping = status?.ping
                val reason: String? = when {
                    stop != null -> stopReasonText(stop)
                    ping != null -> pingReasonText(ping)
                    else -> null
                }
                if (reason != null) {
                    Text(
                        text = reason,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Text(
                    text = stringResource(R.string.status_next),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Карточка «Статистика»: сетка 2×2 и строка про исключённые файлы. */
@Composable
private fun StatsCard(
    overview: Overview?,
    status: SyncStatus?,
    onOpen: (Screen) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.status_stats_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile(
                    value = (overview?.onPi ?: 0).toString(),
                    label = stringResource(R.string.status_stat_on_pi),
                    modifier = Modifier.weight(1f),
                )
                StatTile(
                    value = (overview?.viaDrive ?: 0).toString(),
                    label = stringResource(R.string.status_stat_via_drive),
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile(
                    value = (overview?.lastWeek ?: 0).toString(),
                    label = stringResource(R.string.status_stat_last_week),
                    modifier = Modifier.weight(1f),
                )
                StatTile(
                    value = (status?.failed ?: 0).toString(),
                    label = stringResource(R.string.status_stat_failed),
                    modifier = Modifier.weight(1f),
                )
            }
            val excluded = overview?.excluded ?: 0
            if (excluded > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { onOpen(Screen.PICKER) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = pluralStringResource(
                            R.plurals.status_excluded_count,
                            excluded,
                            excluded,
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        painter = painterResource(R.drawable.ic_chevron),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Плитка статистики: число и подпись. */
@Composable
private fun StatTile(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.background,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Янтарная карточка предупреждения. */
@Composable
private fun WarningCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val base = if (onClick != null) {
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
    } else {
        modifier.fillMaxWidth()
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = WarnBackground,
        contentColor = WarnContent,
        modifier = base,
    ) {
        Box(modifier = Modifier.padding(16.dp)) {
            content()
        }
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
