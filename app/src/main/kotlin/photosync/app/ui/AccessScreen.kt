package photosync.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import photosync.app.media.MediaAccess

/**
 * Экран «Доступы»: разрешения и ограничение работы в фоне.
 * Всё состояние приходит параметрами, действия — через колбэки.
 */
@Composable
fun AccessScreen(
    access: MediaAccess,
    locationGranted: Boolean,
    notificationsGranted: Boolean,
    batteryUnrestricted: Boolean,
    path: List<Crumb>,
    onBack: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            ScreenHeader(
                title = stringResource(R.string.access_title),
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
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val mediaOk = access == MediaAccess.FULL
                    val mediaText = when (access) {
                        MediaAccess.FULL -> stringResource(R.string.access_media_full)
                        MediaAccess.PARTIAL -> stringResource(R.string.access_media_partial)
                        MediaAccess.NONE -> stringResource(R.string.access_media_none)
                    }
                    AccessRow(
                        title = stringResource(R.string.access_media_title),
                        ok = mediaOk,
                        text = mediaText,
                        onOpenSettings = if (mediaOk) null else onOpenAppSettings,
                    )

                    AccessRow(
                        title = stringResource(R.string.access_location_title),
                        ok = locationGranted,
                        text = stringResource(
                            if (locationGranted) {
                                R.string.access_location_ok
                            } else {
                                R.string.access_location_no
                            },
                        ),
                        onOpenSettings = if (locationGranted) null else onOpenAppSettings,
                    )

                    AccessRow(
                        title = stringResource(R.string.access_notifications_title),
                        ok = notificationsGranted,
                        text = stringResource(
                            if (notificationsGranted) {
                                R.string.access_notifications_ok
                            } else {
                                R.string.access_notifications_no
                            },
                        ),
                        onOpenSettings = if (notificationsGranted) null else onOpenAppSettings,
                    )
                }
            }

            if (!batteryUnrestricted) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xFFFFF4E0),
                    contentColor = Color(0xFF6B4100),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            StatusCircle(ok = false)
                            Text(
                                text = stringResource(R.string.access_battery_limited_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Text(
                            text = stringResource(R.string.access_battery_limited_text),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Button(
                            onClick = onOpenBatterySettings,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                        ) {
                            Text(stringResource(R.string.access_battery_unlock))
                        }
                        Text(
                            text = stringResource(R.string.status_battery_hint),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        StatusCircle(ok = true)
                        Text(
                            text = stringResource(R.string.access_battery_ok),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        }
    }
}

/** Пункт доступа: значок состояния, заголовок, пояснение и кнопка настроек при невыполнении. */
@Composable
private fun AccessRow(
    title: String,
    ok: Boolean,
    text: String,
    onOpenSettings: (() -> Unit)?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StatusCircle(ok = ok)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (!ok && onOpenSettings != null) {
            OutlinedButton(
                onClick = onOpenSettings,
                modifier = Modifier.height(48.dp),
            ) {
                Text(stringResource(R.string.access_open_settings))
            }
        }
    }
}

/** Кружок 28.dp: зелёный с галочкой или янтарный с восклицательным знаком. */
@Composable
private fun StatusCircle(ok: Boolean) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(if (ok) Color(0xFFE8F5E9) else Color(0xFFFFF4E0)),
        contentAlignment = Alignment.Center,
    ) {
        if (ok) {
            Icon(
                painter = painterResource(R.drawable.ic_check),
                contentDescription = null,
                tint = Color(0xFF1B5E20),
                modifier = Modifier.size(18.dp),
            )
        } else {
            Text(
                text = stringResource(R.string.access_badge_attention),
                style = MaterialTheme.typography.labelLarge,
                color = Color(0xFF6B4100),
            )
        }
    }
}
