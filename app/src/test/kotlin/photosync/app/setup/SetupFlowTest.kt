package photosync.app.setup

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import photosync.core.PiConfig
import photosync.core.ProbeResult

class SetupFlowTest {

    private companion object {
        const val ADDRESS = "http://192.168.1.10:8080"
        const val BASE = "$ADDRESS/"
        const val ARCHIVE_ID = "11111111-2222-3333-4444-555555555555"
        const val OTHER_ID = "99999999-8888-7777-6666-555555555555"
        const val TOKEN = "secret-token-value-0123456789abcdef"
        const val QR = "photosync:setup?v=1&url=$ADDRESS&token=$TOKEN&id=$ARCHIVE_ID"
    }

    private var probeResult: ProbeResult = ProbeResult.Found(ARCHIVE_ID)
    private var checkTokenError: SetupError? = null
    private var savePiFails = false
    private var savePiGate: CompletableDeferred<Unit>? = null
    private val probeCalls = mutableListOf<HttpUrl>()
    private val checkTokenCalls = mutableListOf<PiConfig>()
    private val saved = mutableListOf<PiConfig>()

    private fun newFlow(io: CoroutineDispatcher) = SetupFlow(
        probe = { url ->
            probeCalls += url
            probeResult
        },
        checkToken = { config ->
            checkTokenCalls += config
            checkTokenError
        },
        savePi = { config ->
            if (savePiFails) throw IllegalStateException("keystore")
            saved += config
            savePiGate?.await()
        },
        io = io,
    )

    // --- QR ---

    @Test
    fun `qr with matching archive id checks token and saves`() = runTest {
        val flow = newFlow(UnconfinedTestDispatcher(testScheduler))
        flow.onQr(QR)
        assertEquals(SetupState.Done, flow.state.value)
        assertEquals(listOf(BASE.toHttpUrl()), probeCalls)
        assertEquals(1, checkTokenCalls.size)
        assertEquals(TOKEN, saved.single().token)
        assertEquals(ARCHIVE_ID, saved.single().archiveId)
    }

    @Test
    fun `qr with foreign archive does not check token or save`() = runTest {
        probeResult = ProbeResult.Found(OTHER_ID)
        val flow = newFlow(UnconfinedTestDispatcher(testScheduler))
        flow.onQr(QR)
        assertEquals(SetupState.Input(SetupError.FOREIGN), flow.state.value)
        assertTrue("токен не проверяется", checkTokenCalls.isEmpty())
        assertTrue("ничего не сохраняется", saved.isEmpty())
    }

    @Test
    fun `probe failures become matching input errors`() = runTest {
        val flow = newFlow(UnconfinedTestDispatcher(testScheduler))
        probeResult = ProbeResult.Unreachable
        flow.onQr(QR)
        assertEquals(SetupState.Input(SetupError.UNREACHABLE), flow.state.value)

        probeResult = ProbeResult.Unavailable
        flow.onManual(ADDRESS, TOKEN)
        assertEquals(SetupState.Input(SetupError.ARCHIVE_UNAVAILABLE), flow.state.value)
        assertTrue(checkTokenCalls.isEmpty())
        assertTrue(saved.isEmpty())
    }

    // --- ручной ввод и подтверждение ---

    @Test
    fun `manual input waits for confirm before checking token`() = runTest {
        val flow = newFlow(UnconfinedTestDispatcher(testScheduler))
        flow.onManual(ADDRESS, TOKEN)
        assertEquals(SetupState.Confirm(BASE, ARCHIVE_ID), flow.state.value)
        assertTrue("до confirm токен не проверяется", checkTokenCalls.isEmpty())
        assertTrue(saved.isEmpty())

        flow.confirm()
        assertEquals(SetupState.Done, flow.state.value)
        assertEquals(1, checkTokenCalls.size)
        assertEquals(TOKEN, saved.single().token)
        assertEquals(ARCHIVE_ID, saved.single().archiveId)
    }

    @Test
    fun `cancel from confirm returns to input and forgets data`() = runTest {
        val flow = newFlow(UnconfinedTestDispatcher(testScheduler))
        flow.onManual(ADDRESS, TOKEN)
        flow.cancel()
        assertEquals(SetupState.Input(null), flow.state.value)

        flow.confirm()
        assertTrue("после cancel confirm ничего не делает", checkTokenCalls.isEmpty())
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `wrong token is not saved`() = runTest {
        checkTokenError = SetupError.WRONG_TOKEN
        val flow = newFlow(UnconfinedTestDispatcher(testScheduler))
        flow.onQr(QR)
        assertEquals(SetupState.Input(SetupError.WRONG_TOKEN), flow.state.value)
        assertTrue("токен не сохраняется", saved.isEmpty())
    }

    // --- сбой сохранения ---

    @Test
    fun `save failure becomes storage error and flow recovers`() = runTest {
        savePiFails = true
        val flow = newFlow(UnconfinedTestDispatcher(testScheduler))
        flow.onQr(QR)
        assertEquals(SetupState.Input(SetupError.STORAGE), flow.state.value)

        savePiFails = false
        flow.onQr(QR)
        assertEquals(SetupState.Done, flow.state.value)
        assertEquals(TOKEN, saved.single().token)
    }

    // --- ошибки разбора ---

    @Test
    fun `each parse error becomes input with matching error`() = runTest {
        val cases = mapOf(
            "hello" to SetupError.FORMAT,
            "photosync:setup?v=1&url=$ADDRESS&url=$ADDRESS&token=$TOKEN&id=$ARCHIVE_ID" to SetupError.FORMAT,
            "photosync:setup?v=2&url=$ADDRESS&token=$TOKEN&id=$ARCHIVE_ID" to SetupError.VERSION,
            "photosync:setup?v=1&token=$TOKEN&id=$ARCHIVE_ID" to SetupError.ADDRESS,
            "photosync:setup?v=1&url=ftp://example.com&token=$TOKEN&id=$ARCHIVE_ID" to SetupError.ADDRESS,
            "photosync:setup?v=1&url=&token=$TOKEN&id=$ARCHIVE_ID" to SetupError.ADDRESS,
            "photosync:setup?v=1&url=$ADDRESS&id=$ARCHIVE_ID" to SetupError.TOKEN,
            "photosync:setup?v=1&url=$ADDRESS&token=short&id=$ARCHIVE_ID" to SetupError.TOKEN,
            "photosync:setup?v=1&url=$ADDRESS&token=$TOKEN" to SetupError.ARCHIVE_ID,
            "photosync:setup?v=1&url=$ADDRESS&token=$TOKEN&id=not-a-uuid" to SetupError.ARCHIVE_ID,
        )
        val flow = newFlow(UnconfinedTestDispatcher(testScheduler))
        for ((text, expected) in cases) {
            flow.onQr(text)
            assertEquals("текст: $text", SetupState.Input(expected), flow.state.value)
        }
        assertTrue("при ошибке разбора probe не вызывается", probeCalls.isEmpty())
        assertTrue(checkTokenCalls.isEmpty())
        assertTrue(saved.isEmpty())
    }

    // --- повторные вызовы и отмена ---

    @Test
    fun `calls during checking are ignored`() = runTest {
        val gate = CompletableDeferred<Unit>()
        savePiGate = gate
        val flow = newFlow(StandardTestDispatcher(testScheduler))
        val job = launch { flow.onQr(QR) }
        advanceUntilIdle()
        assertEquals(SetupState.Checking, flow.state.value)

        flow.onQr("hello")
        flow.onManual(ADDRESS, TOKEN)
        flow.cancel()
        advanceUntilIdle()
        assertEquals(SetupState.Checking, flow.state.value)
        assertEquals("новые вызовы не запускают probe", 1, probeCalls.size)

        gate.complete(Unit)
        job.join()
        assertEquals(SetupState.Done, flow.state.value)
        assertEquals(1, saved.size)
    }

    @Test
    fun `cancellation during checking returns to input`() = runTest {
        val gate = CompletableDeferred<Unit>()
        savePiGate = gate
        val flow = newFlow(StandardTestDispatcher(testScheduler))
        val job = launch { flow.onQr(QR) }
        advanceUntilIdle()
        assertEquals(SetupState.Checking, flow.state.value)

        job.cancelAndJoin()
        assertEquals(SetupState.Input(null), flow.state.value)
    }
}
