package photosync.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.TimeZone
import photosync.app.R
import photosync.app.settings.AppSettings
import photosync.core.SyncSettings

/** С какого момента отправлять файлы. */
sealed interface StartFrom {
    /** Только новые с текущего момента (сохраняется как текущее время). */
    data object NewOnly : StartFrom

    /** Всё (startFromMillis == 0). */
    data object All : StartFrom

    /** Начиная с даты (startFromMillis > 0). */
    data class Date(val millis: Long) : StartFrom
}

/**
 * Экран «Режим отправки»: цель, что отправлять и условия.
 * Всё состояние приходит параметрами, изменения — через колбэки.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModeScreen(
    settings: AppSettings,
    excludedCount: Int,
    path: List<Crumb>,
    onBack: () -> Unit,
    onTarget: (SyncSettings.Target) -> Unit,
    onDriveAfterDays: (Int) -> Unit,
    onRequireCharging: (Boolean) -> Unit,
    onStartFrom: (StartFrom) -> Unit,
    onOpenFolders: () -> Unit,
    onOpenPicker: () -> Unit,
) {
    var showStartDialog by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            ScreenHeader(
                title = stringResource(R.string.mode_title),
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
            ModeCard(title = stringResource(R.string.mode_target_title)) {
                TargetRow(
                    title = stringResource(R.string.mode_target_auto),
                    hint = stringResource(R.string.mode_target_auto_hint),
                    selected = settings.target == SyncSettings.Target.AUTO,
                    onSelect = { onTarget(SyncSettings.Target.AUTO) },
                )
                TargetRow(
                    title = stringResource(R.string.mode_target_pi),
                    hint = stringResource(R.string.mode_target_pi_hint),
                    selected = settings.target == SyncSettings.Target.PI_ONLY,
                    onSelect = { onTarget(SyncSettings.Target.PI_ONLY) },
                )
                TargetRow(
                    title = stringResource(R.string.mode_target_drive),
                    hint = stringResource(R.string.mode_target_drive_hint),
                    selected = settings.target == SyncSettings.Target.DRIVE_ONLY,
                    onSelect = { onTarget(SyncSettings.Target.DRIVE_ONLY) },
                )
            }

            ModeCard(title = stringResource(R.string.mode_what_title)) {
                Text(
                    text = stringResource(R.string.mode_what_text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val foldersText = settings.folders
                    .joinToString(", ") { it.removeSuffix("/") }
                LinkRow(
                    text = stringResource(R.string.mode_folders, foldersText),
                    onClick = onOpenFolders,
                )
                LinkRow(
                    text = stringResource(
                        R.string.mode_start,
                        startFromSummary(settings.startFromMillis),
                    ),
                    onClick = { showStartDialog = true },
                )
                LinkRow(
                    text = pluralStringResource(
                        R.plurals.mode_excluded_count,
                        excludedCount,
                        excludedCount,
                    ),
                    onClick = onOpenPicker,
                )
            }

            ModeCard(title = stringResource(R.string.mode_conditions_title)) {
                if (settings.target == SyncSettings.Target.AUTO) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.mode_drive_days_title),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                text = stringResource(R.string.mode_drive_days_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedIconButton(
                            onClick = { onDriveAfterDays(settings.driveAfterDays - 1) },
                            enabled = settings.driveAfterDays > 0,
                            modifier = Modifier.size(40.dp),
                        ) {
                            Text(stringResource(R.string.mode_minus))
                        }
                        Text(
                            text = settings.driveAfterDays.toString(),
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.widthIn(min = 24.dp),
                        )
                        OutlinedIconButton(
                            onClick = { onDriveAfterDays(settings.driveAfterDays + 1) },
                            enabled = settings.driveAfterDays < 30,
                            modifier = Modifier.size(40.dp),
                        ) {
                            Text(stringResource(R.string.mode_plus))
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = settings.requireCharging,
                            role = Role.Switch,
                            onValueChange = onRequireCharging,
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.mode_charging),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            text = stringResource(R.string.mode_charging_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = settings.requireCharging, onCheckedChange = null)
                }

                Text(
                    text = stringResource(R.string.mode_wifi),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (showStartDialog) {
            StartChooserDialog(
                onDismiss = { showStartDialog = false },
                onNewOnly = {
                    showStartDialog = false
                    onStartFrom(StartFrom.NewOnly)
                },
                onAll = {
                    showStartDialog = false
                    onStartFrom(StartFrom.All)
                },
                onPickDate = {
                    showStartDialog = false
                    showDatePicker = true
                },
            )
        }

        if (showDatePicker) {
            StartDatePickerDialog(
                onDismiss = { showDatePicker = false },
                onDateSelected = { onStartFrom(StartFrom.Date(it)) },
            )
        }
    }
}

/** Карточка раздела настроек. */
@Composable
private fun ModeCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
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
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

/** Строка-ссылка со стрелкой вправо. */
@Composable
private fun LinkRow(
    text: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = text,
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

/** Строка с RadioButton: нажимается целиком. */
@Composable
private fun TargetRow(
    title: String,
    hint: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onSelect,
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = hint,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Выбор «какие файлы отправлять»: новые, все или дата. */
@Composable
private fun StartChooserDialog(
    onDismiss: () -> Unit,
    onNewOnly: () -> Unit,
    onAll: () -> Unit,
    onPickDate: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.mode_start_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onNewOnly,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Text(stringResource(R.string.mode_start_new))
                }
                OutlinedButton(
                    onClick = onAll,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Text(stringResource(R.string.mode_start_all_option))
                }
                OutlinedButton(
                    onClick = onPickDate,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Text(stringResource(R.string.mode_pick_date))
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.mode_date_cancel))
            }
        },
    )
}

/** Текущее значение «какие файлы отправлять» для строки «Начиная с: …». */
@Composable
private fun startFromSummary(startFromMillis: Long?): String = when {
    startFromMillis == null -> stringResource(R.string.mode_start_none)
    startFromMillis == 0L -> stringResource(R.string.mode_start_all)
    else -> stringResource(
        R.string.mode_start_date,
        DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(startFromMillis)),
    )
}

/**
 * Диалог выбора даты. selectedDateMillis — полночь UTC: переводим в начало этого дня
 * по местному времени.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StartDatePickerDialog(
    onDismiss: () -> Unit,
    onDateSelected: (Long) -> Unit,
) {
    val state = rememberDatePickerState()
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    state.selectedDateMillis?.let {
                        onDateSelected(utcMidnightToLocalStart(it))
                    }
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.mode_date_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.mode_date_cancel))
            }
        },
    ) {
        DatePicker(state = state)
    }
}

/** Полночь UTC [millis] -> начало этого же календарного дня по местному времени. */
private fun utcMidnightToLocalStart(millis: Long): Long {
    val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = millis }
    return Calendar.getInstance().apply {
        clear()
        set(
            utc.get(Calendar.YEAR),
            utc.get(Calendar.MONTH),
            utc.get(Calendar.DAY_OF_MONTH),
            0, 0, 0,
        )
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
