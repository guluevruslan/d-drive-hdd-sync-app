package photosync.core

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.net.ServerSocket
import java.util.concurrent.TimeUnit

class PiClientTest {

    private lateinit var server: MockWebServer
    private val archiveId = "11111111-2222-3333-4444-555555555555"
    private val token = "secret-token-value"
    private val sha = "a".repeat(64)

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.close()
    }

    private fun config() = PiConfig(server.url("/"), token, archiveId)

    private fun client() = PiClient(config())

    // --- ping ---

    @Test
    fun `ping home when body matches archive id`() {
        server.enqueue(MockResponse(code = 200, body = "  $archiveId\n"))
        assertEquals(PingResult.HOME, client().ping())
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/ping", request.target)
        assertNull(request.headers["Authorization"], "ping идёт без токена")
    }

    @Test
    fun `ping compares trimmed body ignoring case`() {
        server.enqueue(MockResponse(code = 200, body = archiveId.uppercase()))
        assertEquals(PingResult.HOME, client().ping())
    }

    @Test
    fun `ping foreign when body differs`() {
        server.enqueue(MockResponse(code = 200, body = "99999999-8888-7777-6666-555555555555"))
        assertEquals(PingResult.FOREIGN, client().ping())
        assertNull(server.takeRequest().headers["Authorization"])
    }

    @Test
    fun `ping unavailable on 503`() {
        server.enqueue(MockResponse(code = 503, body = "archive down"))
        assertEquals(PingResult.UNAVAILABLE, client().ping())
    }

    @Test
    fun `ping unreachable on other status`() {
        server.enqueue(MockResponse(code = 404))
        assertEquals(PingResult.UNREACHABLE, client().ping())
    }

    @Test
    fun `ping unreachable on closed port`() {
        val port = ServerSocket(0).use { it.localPort }
        val config = PiConfig("http://127.0.0.1:$port/".toHttpUrl(), token, archiveId)
        assertEquals(PingResult.UNREACHABLE, PiClient(config).ping())
    }

    // --- probe ---

    @Test
    fun `probe found on 200 with uuid body and without authorization`() {
        server.enqueue(MockResponse(code = 200, body = "  $archiveId\n"))
        assertEquals(ProbeResult.Found(archiveId), PiClient.probe(server.url("/")))
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/ping", request.target)
        assertNull(request.headers["Authorization"], "probe идёт без токена")
    }

    @Test
    fun `probe lowercases uuid from body`() {
        server.enqueue(MockResponse(code = 200, body = archiveId.uppercase()))
        assertEquals(ProbeResult.Found(archiveId), PiClient.probe(server.url("/")))
    }

    @Test
    fun `probe unreachable on 200 with non-uuid body`() {
        for (body in listOf("hello", "", "11111111-2222-3333-4444-55", "not-a-uuid-at-all-here")) {
            server.enqueue(MockResponse(code = 200, body = body))
            assertEquals(ProbeResult.Unreachable, PiClient.probe(server.url("/")), "тело: $body")
        }
    }

    @Test
    fun `probe unavailable on 503`() {
        server.enqueue(MockResponse(code = 503, body = "archive down"))
        assertEquals(ProbeResult.Unavailable, PiClient.probe(server.url("/")))
    }

    @Test
    fun `probe unreachable on other status`() {
        server.enqueue(MockResponse(code = 404))
        assertEquals(ProbeResult.Unreachable, PiClient.probe(server.url("/")))
    }

    @Test
    fun `probe unreachable on closed port`() {
        val port = ServerSocket(0).use { it.localPort }
        assertEquals(ProbeResult.Unreachable, PiClient.probe("http://127.0.0.1:$port/".toHttpUrl()))
    }

    // --- exists ---

    @Test
    fun `exists true on 200`() {
        server.enqueue(MockResponse(code = 200))
        assertTrue(client().exists(sha))
        val request = server.takeRequest()
        assertEquals("HEAD", request.method)
        assertEquals("/files/$sha", request.target)
        assertEquals("Bearer $token", request.headers["Authorization"])
    }

    @Test
    fun `exists false on 404`() {
        server.enqueue(MockResponse(code = 404))
        assertFalse(client().exists(sha))
    }

    @Test
    fun `exists maps every error code to a reason`() {
        val cases = mapOf(
            400 to PiException.Reason.BAD_REQUEST,
            401 to PiException.Reason.UNAUTHORIZED,
            422 to PiException.Reason.HASH_MISMATCH,
            503 to PiException.Reason.UNAVAILABLE,
            507 to PiException.Reason.NO_SPACE,
            500 to PiException.Reason.SERVER_ERROR,
            302 to PiException.Reason.SERVER_ERROR,
        )
        for ((code, reason) in cases) {
            server.enqueue(MockResponse(code = code, body = "problem body"))
            val error = assertThrows(PiException::class.java) { client().exists(sha) }
            assertEquals(reason, error.reason, "код $code")
            assertEquals(code, error.code, "код $code")
            assertTrue(error.message!!.contains(code.toString()), "код $code")
            assertFalse(error.message!!.contains(token), "код $code")
        }
    }

    // --- upload ---

    @Test
    fun `upload created on 201 with full request check`() {
        server.enqueue(MockResponse(code = 201, body = "2025/01/IMG.jpg"))
        val data = ByteArray(300) { it.toByte() }
        val result = client().upload(sha, "IMG 100.jpg", 1_700_000_000_123L, data.size.toLong()) {
            ByteArrayInputStream(data)
        }
        assertTrue(result.created)
        assertEquals("2025/01/IMG.jpg", result.path)

        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/files/$sha", request.target)
        assertEquals("Bearer $token", request.headers["Authorization"])
        assertEquals("IMG%20100.jpg", request.headers["X-File-Name"])
        assertEquals("1700000000123", request.headers["X-File-Modified"])
        assertEquals(data.size.toString(), request.headers["Content-Length"])
        assertArrayEquals(data, request.body!!.toByteArray())
    }

    @Test
    fun `upload not created on 200`() {
        server.enqueue(MockResponse(code = 200, body = "  2025/01/old.jpg\n"))
        val data = "hello".toByteArray()
        val result = client().upload(sha, "a.jpg", null, data.size.toLong()) { ByteArrayInputStream(data) }
        assertFalse(result.created)
        assertEquals("2025/01/old.jpg", result.path)
        val request = server.takeRequest()
        assertNull(request.headers["X-File-Modified"], "без даты заголовка нет")
        assertEquals(data.size.toString(), request.headers["Content-Length"])
        assertArrayEquals(data, request.body!!.toByteArray())
    }

    @Test
    fun `x-file-name percent encodes unicode space plus and percent`() {
        server.enqueue(MockResponse(code = 201, body = "p"))
        val data = ByteArray(0)
        client().upload(sha, "фото 100% +😀.jpg", null, 0L) { ByteArrayInputStream(data) }
        val expected = "%D1%84%D0%BE%D1%82%D0%BE%20100%25%20%2B%F0%9F%98%80.jpg"
        assertEquals(expected, server.takeRequest().headers["X-File-Name"])
    }

    @Test
    fun `upload maps every error code to a reason`() {
        val cases = mapOf(
            400 to PiException.Reason.BAD_REQUEST,
            401 to PiException.Reason.UNAUTHORIZED,
            422 to PiException.Reason.HASH_MISMATCH,
            503 to PiException.Reason.UNAVAILABLE,
            507 to PiException.Reason.NO_SPACE,
            500 to PiException.Reason.SERVER_ERROR,
            302 to PiException.Reason.SERVER_ERROR,
        )
        val data = ByteArray(4)
        for ((code, reason) in cases) {
            server.enqueue(MockResponse(code = code, body = "problem body"))
            val error = assertThrows(PiException::class.java) {
                client().upload(sha, "a.jpg", null, data.size.toLong()) { ByteArrayInputStream(data) }
            }
            assertEquals(reason, error.reason, "код $code")
            assertEquals(code, error.code, "код $code")
            assertTrue(error.message!!.contains(code.toString()), "код $code")
            assertFalse(error.message!!.contains(token), "код $code")
        }
    }

    @Test
    fun `error body is read at most 1kb and message stays short`() {
        // OkHttp не отдаёт тело у HEAD, поэтому большая ошибка проверяется на PUT
        val bigBody = "x".repeat(1024 * 1024)
        server.enqueue(MockResponse(code = 500, body = bigBody))
        val data = ByteArray(1)
        val error = assertThrows(PiException::class.java) {
            client().upload(sha, "a.jpg", null, data.size.toLong()) { ByteArrayInputStream(data) }
        }
        assertEquals(500, error.code)
        assertTrue(error.message!!.length < 300, "сообщение короткое: ${error.message!!.length}")
        assertFalse(error.message!!.contains(bigBody.take(2000)), "тело не читается целиком")
    }

    // --- редиректы и утечка токена ---

    @Test
    fun `302 to another server is not followed`() {
        val other = MockWebServer()
        other.start()
        try {
            server.enqueue(
                MockResponse(
                    code = 302,
                    headers = Headers.headersOf("Location", other.url("/next").toString()),
                )
            )
            val error = assertThrows(PiException::class.java) { client().exists(sha) }
            assertEquals(PiException.Reason.SERVER_ERROR, error.reason)
            assertEquals(302, error.code)
            assertNull(other.takeRequest(1, TimeUnit.SECONDS), "второй сервер запроса не получает")
        } finally {
            other.close()
        }
    }

    @Test
    fun `token is absent from config toString and exception messages`() {
        val config = PiConfig(server.url("/"), token, archiveId)
        assertFalse(config.toString().contains(token))
        assertTrue(config.toString().contains(archiveId))

        // тело читается у PUT: OkHttp не читает body у HEAD-ответов
        server.enqueue(MockResponse(code = 401, body = "unauthorized"))
        val data = ByteArray(1)
        val error = assertThrows(PiException::class.java) {
            PiClient(config).upload(sha, "a.jpg", null, data.size.toLong()) { ByteArrayInputStream(data) }
        }
        assertFalse(error.message!!.contains(token))
        assertTrue(error.message!!.contains("401"))
        assertTrue(error.message!!.contains("unauthorized"))
    }
}
