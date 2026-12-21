package photosync.app.setup

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import photosync.core.PiClient
import photosync.core.PiConfig
import photosync.core.PiException
import photosync.core.ProbeResult
import photosync.core.SetupException
import photosync.core.SetupPayload

/** Что не прошло при первой настройке. Токен в сообщения не попадает. */
enum class SetupError { FORMAT, VERSION, ADDRESS, TOKEN, ARCHIVE_ID, UNREACHABLE, FOREIGN, ARCHIVE_UNAVAILABLE, WRONG_TOKEN, SERVER_ERROR, STORAGE }

/** Состояния первого экрана настройки. Токена в состояниях нет. */
sealed interface SetupState {
    data class Input(val error: SetupError?) : SetupState
    data object Checking : SetupState
    data class Confirm(val address: String, val archiveId: String) : SetupState
    data object Done : SetupState
}

/**
 * Логика первой настройки без UI: разбор ввода, probe, проверка токена, сохранение.
 * HTTP выполняется на [io]; во время [SetupState.Checking] новые вызовы игнорируются.
 */
class SetupFlow(
    private val probe: (HttpUrl) -> ProbeResult,
    private val checkToken: (PiConfig) -> SetupError?,
    private val savePi: suspend (PiConfig) -> Unit,
    private val io: CoroutineDispatcher,
) {

    private val _state = MutableStateFlow<SetupState>(SetupState.Input(null))
    val state: StateFlow<SetupState> = _state

    /** Данные подтверждения: до confirm токен никуда не отправляется. */
    private var pending: PiConfig? = null

    /** QR: адрес и archive-id обязаны совпасть с Pi, затем проверка токена и сохранение. */
    suspend fun onQr(text: String) {
        if (_state.value is SetupState.Checking) return
        val payload = parse { SetupPayload.parseQr(text) } ?: return
        _state.value = SetupState.Checking
        try {
            when (val result = withContext(io) { probe(payload.baseUrl) }) {
                is ProbeResult.Found -> {
                    if (result.archiveId != payload.archiveId) {
                        _state.value = SetupState.Input(SetupError.FOREIGN)
                        return
                    }
                    val config = PiConfig(payload.baseUrl, payload.token, payload.archiveId!!)
                    val error = withContext(io) { checkToken(config) }
                    if (error != null) {
                        _state.value = SetupState.Input(error)
                        return
                    }
                    if (store(config)) _state.value = SetupState.Done
                }

                ProbeResult.Unavailable -> _state.value = SetupState.Input(SetupError.ARCHIVE_UNAVAILABLE)
                ProbeResult.Unreachable -> _state.value = SetupState.Input(SetupError.UNREACHABLE)
            }
        } catch (e: CancellationException) {
            _state.value = SetupState.Input(null)
            throw e
        }
    }

    /** Ручной ввод: probe, затем подтверждение; archive-id запоминается с Pi. */
    suspend fun onManual(address: String, token: String) {
        if (_state.value is SetupState.Checking) return
        val payload = parse { SetupPayload.fromManual(address, token) } ?: return
        _state.value = SetupState.Checking
        try {
            when (val result = withContext(io) { probe(payload.baseUrl) }) {
                is ProbeResult.Found -> {
                    val config = PiConfig(payload.baseUrl, payload.token, result.archiveId)
                    pending = config
                    _state.value = SetupState.Confirm(payload.baseUrl.toString(), result.archiveId)
                }

                ProbeResult.Unavailable -> _state.value = SetupState.Input(SetupError.ARCHIVE_UNAVAILABLE)
                ProbeResult.Unreachable -> _state.value = SetupState.Input(SetupError.UNREACHABLE)
            }
        } catch (e: CancellationException) {
            _state.value = SetupState.Input(null)
            throw e
        }
    }

    /** Из Confirm: проверка токена, сохранение, Done. Из другого состояния — ничего. */
    suspend fun confirm() {
        val config = pending ?: return
        if (_state.value !is SetupState.Confirm) return
        _state.value = SetupState.Checking
        try {
            val error = withContext(io) { checkToken(config) }
            if (error != null) {
                pending = null
                _state.value = SetupState.Input(error)
                return
            }
            if (store(config)) {
                pending = null
                _state.value = SetupState.Done
            }
        } catch (e: CancellationException) {
            pending = null
            _state.value = SetupState.Input(null)
            throw e
        }
    }

    /** Из Confirm: вернуться к вводу и забыть данные. Из другого состояния — ничего. */
    fun cancel() {
        if (_state.value !is SetupState.Confirm) return
        pending = null
        _state.value = SetupState.Input(null)
    }

    /** Разбор ввода: ошибка поля становится состоянием Input, успех — payload. */
    private fun parse(block: () -> SetupPayload): SetupPayload? = try {
        block()
    } catch (e: SetupException) {
        _state.value = SetupState.Input(SetupError.valueOf(e.field.name))
        null
    }

    /**
     * savePi: отмена пробрасывается; прочий сбой (Keystore, запись) —
     * Input(STORAGE) и забытый pending, false. Успех — true.
     */
    private suspend fun store(config: PiConfig): Boolean = try {
        savePi(config)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        pending = null
        _state.value = SetupState.Input(SetupError.STORAGE)
        false
    }
}

/** Проверка токена: exists с заведомо отсутствующим хешем. Ответ — токен принят. */
fun checkTokenWith(client: PiClient): SetupError? = try {
    client.exists("0".repeat(64))
    null
} catch (e: PiException) {
    when (e.reason) {
        PiException.Reason.UNAUTHORIZED -> SetupError.WRONG_TOKEN
        PiException.Reason.UNAVAILABLE -> SetupError.ARCHIVE_UNAVAILABLE
        else -> SetupError.SERVER_ERROR
    }
} catch (_: IOException) {
    SetupError.UNREACHABLE
}
