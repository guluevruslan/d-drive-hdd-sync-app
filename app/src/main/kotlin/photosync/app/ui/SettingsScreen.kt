package photosync.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selectable
import androidx.compose.foundation.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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
    /** startFromMillis == null: отправлять только новые. */
    data object NewOnly : StartFrom

    /** startFromMillis == 0: отправлять всё. */
    data object All : StartFrom

    /** startFromMillis > 0: отправлять начиная с этой даты. */
    data class Date(val millis: Long) : StartFrom
}

/**
 * Экран настроек. Всё состояние приходит параметрами, изменения — через колбэки.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    onTarget: (SyncSettings.Target) -> Unit,
    onDriveAfterDays: (Int) -> Unit,
    onRequireCharging: (Boolean) -> Unit,
    onStartFrom: (StartFrom) -> Unit,
    onOpenFolders: () -> Unit,
    onReconnect: () -> Unit,
    onBack: () -> Unit,
) {
    var showDatePicker by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    TextButton(onClick = onBack) {
                        Text(stringResource(R.string.settings_back))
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
                text = stringResource(R.string.settings_target_label),
                style = MaterialTheme.typography.titleMedium,
            )
            val targetTitle = when (settings.target) {
                SyncSettings.Target.AUTO -> R.string.settings_target_auto
                SyncSettings.Target.PI_ONLY -> R.string.settings_target_pi
                SyncSettings.Target.DRIVE_ONLY -> R.string.settings_target_drive
            }
            Text(
                text = stringResource(R.string.settings_target_current, stringResource(targetTitle)),
                style = MaterialTheme.typography.bodyMedium,
            )
            TargetRow(
                title = stringResource(R.string.settings_target_auto),
                hint = stringResource(R.string.settings_target_auto_hint),
                selected = settings.target == SyncSettings.Target.AUTO,
                onSelect = { onTarget(SyncSettings.Target.AUTO) },
            )
            TargetRow(
                title = stringResource(R.string.settings_target_pi),
                hint = stringResource(R.string.settings_target_pi_hint),
                selected = settings.target == SyncSettings.Target.PI_ONLY,
                onSelect = { onTarget(SyncSettings.Target.PI_ONLY) },
            )
            TargetRow(
                title = stringResource(R.string.settings_target_drive),
                hint = stringResource(R.string.settings_target_drive_hint),
                selected = settings.target == SyncSettings.Target.DRIVE_ONLY,
                onSelect = { onTarget(SyncSettings.Target.DRIVE_ONLY) },
            )

            HorizontalDivider()

            Text(
                text = stringResource(R.string.settings_days_label),
                style = MaterialTheme.typography.titleMedium,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                TextButton(
                    onClick = { onDriveAfterDays(settings.driveAfterDays - 1) },
                    enabled = settings.driveAfterDays > 0,
                ) {
                    Text(stringResource(R.string.settings_minus))
                }
                Text(
                    text = if (settings.driveAfterDays == 0) {
                        stringResource(R.string.settings_days_same_day)
                    } else {
                        pluralStringResource(
                            R.plurals.settings_days_count,
                            settings.driveAfterDays,
                            settings.driveAfterDays,
                        )
                    },
                    style = MaterialTheme.typography.bodyLarge,
                )
                TextButton(
                    onClick = { onDriveAfterDays(settings.driveAfterDays + 1) },
                    enabled = settings.driveAfterDays < 30,
                ) {
                    Text(stringResource(R.string.settings_plus))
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
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_charging),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = stringResource(R.string.settings_charging_hint),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Switch(checked = settings.requireCharging, onCheckedChange = null)
            }

            HorizontalDivider()

            Text(
                text = stringResource(R.string.settings_start_label),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(
                    R.string.settings_start_current,
                    startFromSummary(settings.startFromMillis),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            val currentStart = startFromOf(settings.startFromMillis)
            StartRow(
                title = stringResource(R.string.settings_start_new),
                selected = currentStart is StartFrom.NewOnly,
                onSelect = { onStartFrom(StartFrom.NewOnly) },
            )
            StartRow(
                title = stringResource(R.string.settings_start_all),
                selected = currentStart is StartFrom.All,
                onSelect = { onStartFrom(StartFrom.All) },
            )
            StartRow(
                title = stringResource(R.string.settings_start_date),
                selected = currentStart is StartFrom.Date,
                onSelect = {
                    val millis = (currentStart as? StartFrom.Date)?.millis
                        ?: System.currentTimeMillis()
                    onStartFrom(StartFrom.Date(millis))
                },
            )
            if (currentStart is StartFrom.Date) {
                TextButton(onClick = { showDatePicker = true }) {
                    Text(stringResource(R.string.settings_pick_date))
                }
            }

            HorizontalDivider()

            Text(
                text = settings.piUrl?.let {
                    stringResource(R.string.settings_pi_address, it)
                } ?: stringResource(R.string.settings_pi_missing),
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(onClick = onReconnect) {
                Text(stringResource(R.string.settings_reconnect))
            }
            Button(onClick = onOpenFolders) {
                Text(stringResource(R.string.folders_title))
            }
        }

        if (showDatePicker) {
            StartDatePickerDialog(
                onDismiss = { showDatePicker = false },
                onDateSelected = { onStartFrom(StartFrom.Date(it)) },
            )
        }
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
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(text = hint, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Короткая строка с RadioButton: нажимается целиком. */
@Composable
private fun StartRow(
    title: String,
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
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(text = title, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Текущее значение «какие файлы отправлять» для строки «Сейчас: …». */
@Composable
private fun startFromSummary(startFromMillis: Long?): String = when {
    startFromMillis == null -> stringResource(R.string.settings_start_new)
    startFromMillis == 0L -> stringResource(R.string.settings_start_all)
    else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(startFromMillis))
}

/** Начальное значение из настроек. */
private fun startFromOf(startFromMillis: Long?): StartFrom = when (startFromMillis) {
    null -> StartFrom.NewOnly
    0L -> StartFrom.All
    else -> StartFrom.Date(startFromMillis)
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
                Text(stringResource(R.string.settings_date_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.settings_date_cancel))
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
