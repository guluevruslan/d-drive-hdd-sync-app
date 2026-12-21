package photosync.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import photosync.app.R
import photosync.app.media.MediaAccess
import photosync.app.setup.SetupError
import photosync.app.setup.SetupState

/**
 * Экран первой настройки без состояния приложения: данные и обработчики
 * приходят параметрами. Токен живёт только в remember и на экран не выводится.
 */
@Composable
fun SetupScreen(
    access: MediaAccess,
    state: SetupState,
    onRequestAccess: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onScan: () -> Unit,
    onManual: (address: String, token: String) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    // Введённое живёт вне when: при Checking шаг ввода уходит с экрана,
    // но значения не должны теряться. Только remember — в сохранённое
    // состояние (rememberSaveable) токен попадать не должен.
    var showManual by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    LaunchedEffect(state) {
        if (state == SetupState.Done) {
            token = ""
            address = ""
            showManual = false
        }
    }
    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (access != MediaAccess.FULL) {
                AccessStep(
                    partial = access == MediaAccess.PARTIAL,
                    onRequestAccess = onRequestAccess,
                    onOpenAppSettings = onOpenAppSettings,
                )
            } else {
                when (val current = state) {
                    is SetupState.Input -> InputStep(
                        error = current.error,
                        showManual = showManual,
                        address = address,
                        token = token,
                        onScan = onScan,
                        onToggleManual = { showManual = !showManual },
                        onAddressChange = { address = it },
                        onTokenChange = { token = it },
                        onManual = onManual,
                    )

                    SetupState.Checking -> CheckingStep()
                    is SetupState.Confirm -> ConfirmStep(
                        address = current.address,
                        archiveId = current.archiveId,
                        onConfirm = onConfirm,
                        onCancel = onCancel,
                    )

                    SetupState.Done -> DoneStep()
                }
            }
        }
    }
}

/** Шаг 1: зачем нужен доступ; при частичном доступе — вторая кнопка в настройки. */
@Composable
private fun AccessStep(
    partial: Boolean,
    onRequestAccess: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    Text(
        text = stringResource(R.string.setup_access_title),
        style = MaterialTheme.typography.headlineSmall,
    )
    Text(
        text = stringResource(R.string.setup_access_body),
        style = MaterialTheme.typography.bodyMedium,
    )
    Button(
        onClick = onRequestAccess,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.setup_access_grant))
    }
    if (partial) {
        Text(
            text = stringResource(R.string.setup_access_partial),
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedButton(
            onClick = onOpenAppSettings,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.setup_access_open_settings))
        }
    }
}

/** Шаг 2: QR или ручной ввод, ошибка разбора или проверки. */
@Composable
private fun InputStep(
    error: SetupError?,
    showManual: Boolean,
    address: String,
    token: String,
    onScan: () -> Unit,
    onToggleManual: () -> Unit,
    onAddressChange: (String) -> Unit,
    onTokenChange: (String) -> Unit,
    onManual: (address: String, token: String) -> Unit,
) {
    Text(
        text = stringResource(R.string.setup_input_title),
        style = MaterialTheme.typography.headlineSmall,
    )
    Text(
        text = stringResource(R.string.setup_input_network),
        style = MaterialTheme.typography.bodyMedium,
    )
    if (error != null) {
        Text(
            text = errorText(error),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    Button(
        onClick = onScan,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.setup_scan))
    }

    TextButton(onClick = onToggleManual) {
        Text(stringResource(R.string.setup_manual))
    }
    if (showManual) {
        OutlinedTextField(
            value = address,
            onValueChange = onAddressChange,
            label = { Text(stringResource(R.string.setup_address_label)) },
            placeholder = { Text(stringResource(R.string.setup_address_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = token,
            onValueChange = onTokenChange,
            label = { Text(stringResource(R.string.setup_token_label)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                autoCorrectEnabled = false,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = { onManual(address, token) },
            enabled = address.isNotBlank() && token.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.setup_connect))
        }
    }
}

/** Идёт проверка подключения. */
@Composable
private fun CheckingStep() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CircularProgressIndicator()
        Text(
            text = stringResource(R.string.setup_checking),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

/** Ручной ввод дошёл до Pi: показываем адрес и archive-id на сверку. */
@Composable
private fun ConfirmStep(
    address: String,
    archiveId: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    Text(
        text = stringResource(R.string.setup_confirm_title),
        style = MaterialTheme.typography.headlineSmall,
    )
    Text(
        text = stringResource(R.string.setup_confirm_address, address),
        style = MaterialTheme.typography.bodyLarge,
    )
    Text(
        text = stringResource(R.string.setup_confirm_archive, archiveId),
        style = MaterialTheme.typography.bodyLarge,
    )
    Text(
        text = stringResource(R.string.setup_confirm_hint),
        style = MaterialTheme.typography.bodyMedium,
    )
    Button(
        onClick = onConfirm,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.setup_confirm_ok))
    }
    OutlinedButton(
        onClick = onCancel,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.setup_confirm_cancel))
    }
}

/** Настройка закончена. */
@Composable
private fun DoneStep() {
    Text(
        text = stringResource(R.string.setup_done),
        style = MaterialTheme.typography.headlineSmall,
    )
}

/** Понятная строка на каждую ошибку, с подсказкой, что сделать. Без else. */
@Composable
private fun errorText(error: SetupError): String = when (error) {
    SetupError.FORMAT -> stringResource(R.string.setup_error_format)
    SetupError.VERSION -> stringResource(R.string.setup_error_version)
    SetupError.ADDRESS -> stringResource(R.string.setup_error_address)
    SetupError.TOKEN -> stringResource(R.string.setup_error_token)
    SetupError.ARCHIVE_ID -> stringResource(R.string.setup_error_archive_id)
    SetupError.UNREACHABLE -> stringResource(R.string.setup_error_unreachable)
    SetupError.FOREIGN -> stringResource(R.string.setup_error_foreign)
    SetupError.ARCHIVE_UNAVAILABLE -> stringResource(R.string.setup_error_archive_unavailable)
    SetupError.WRONG_TOKEN -> stringResource(R.string.setup_error_wrong_token)
    SetupError.SERVER_ERROR -> stringResource(R.string.setup_error_server)
    SetupError.STORAGE -> stringResource(R.string.setup_error_storage)
}
