package photosync.core

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.Headers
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
import java.io.IOException
import java.util.concurrent.TimeUnit

private val SHA = "b".repeat(64)

class DriveClientTest {

    private lateinit var server: MockWebServer
    private val auth = object : DriveAuth {
        override fun token() = "token"
        override fun invalidate(token: String) {}
    }

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.close()
    }

    private fun client(isStopped: () -> Boolean = { false }) =
        DriveClient(DriveApi(auth, apiBase = server.url("/")), isStopped, retryDelayMillis = 1)

    private fun item(size: Long) = MediaItem(
        id = 1,
        name = "IMG.jpg",
        folder = "/DCIM",
        size = size,
        modifiedMillis = 1_700_000_000_000L,
        takenMillis = null,
        addedMillis = 1_700_000_000_000L,
        mimeType = "image/jpeg",
    )

    /** Поиск папки и начало resumable-сессии: адрес сессии — на этом же сервере. */
    private fun beginUpload() {
        server.enqueue(MockResponse(code = 200, body = """{"files":[{"id":"folder-1"}]}"""))
        server.enqueue(
            MockResponse(
                code = 200,
                headers = Headers.headersOf("Location", server.url("/session").toString()),
            )
        )
    }

    private fun bytes(count: Int) = ByteArray(count) { it.toByte() }

    private fun request() = server.takeRequest()

    private fun noMoreRequests() =
        assertNull(server.takeRequest(300, TimeUnit.MILLISECONDS), "лишних запросов нет")

    // --- обычная загрузка ---

    @Test
    fun `upload sends whole body with content length and no authorization`() {
        val data = bytes(8)
        beginUpload()
        server.enqueue(MockResponse(code = 201, body = """{"id":"up-1"}"""))
        client().upload(SHA, item(8)) { ByteArrayInputStream(data) }

        request() // поиск папки
        request() // начало сессии
        val put = request()
        assertEquals("PUT", put.method)
        assertEquals("/session", put.url.encodedPath)
        assertNull(put.headers["Authorization"], "у PUT на адрес сессии нет Authorization")
        assertEquals("8", put.headers["Content-Length"])
        assertNull(put.headers["Content-Range"], "первый PUT без Content-Range")
        assertArrayEquals(data, put.body!!.toByteArray())
        noMoreRequests()
    }

    // --- продолжение ---

    @Test
    fun `after 503 resumes from accepted offset with content range`() {
        val data = bytes(10)
        beginUpload()
        server.enqueue(MockResponse(code = 503))
        server.enqueue(MockResponse(code = 308, headers = Headers.headersOf("Range", "bytes=0-4")))
        server.enqueue(MockResponse(code = 201, body = """{"id":"up-1"}"""))
        client().upload(SHA, item(10)) { ByteArrayInputStream(data) }

        request() // поиск папки
        request() // начало сессии
        request() // упавший PUT
        val status = request()
        assertEquals("PUT", status.method)
        assertEquals("/session", status.url.encodedPath)
        assertEquals("bytes */10", status.headers["Content-Range"])
        assertEquals(0, status.body!!.size, "тело запроса статуса пустое")
        val resumed = request()
        assertEquals("bytes 5-9/10", resumed.headers["Content-Range"])
        assertArrayEquals(data.copyOfRange(5, 10), resumed.body!!.toByteArray())
        noMoreRequests()
    }

    @Test
    fun `308 without range restarts from the beginning`() {
        val data = bytes(10)
        beginUpload()
        server.enqueue(MockResponse(code = 503))
        server.enqueue(MockResponse(code = 308)) // без Range — принято 0 байт
        server.enqueue(MockResponse(code = 201, body = """{"id":"up-1"}"""))
        client().upload(SHA, item(10)) { ByteArrayInputStream(data) }

        request() // поиск папки
        request() // начало сессии
        request() // упавший PUT
        request() // статус
        val resumed = request()
        assertEquals("bytes 0-9/10", resumed.headers["Content-Range"])
        assertArrayEquals(data, resumed.body!!.toByteArray())
        noMoreRequests()
    }

    @Test
    fun `status 200 means upload is done`() {
        beginUpload()
        server.enqueue(MockResponse(code = 503))
        server.enqueue(MockResponse(code = 200))
        client().upload(SHA, item(10)) { ByteArrayInputStream(bytes(10)) }

        request() // поиск папки
        request() // начало сессии
        request() // упавший PUT
        request() // статус: 200 — готово
        noMoreRequests()
    }

    @Test
    fun `four failed puts throw IOException without session url`() {
        beginUpload()
        repeat(3) {
            server.enqueue(MockResponse(code = 503))
            server.enqueue(MockResponse(code = 308))
        }
        server.enqueue(MockResponse(code = 503))
        val error = assertThrows(IOException::class.java) {
            client().upload(SHA, item(10)) { ByteArrayInputStream(bytes(10)) }
        }
        assertFalse(error.message!!.contains("session"), "адреса сессии нет: ${error.message}")
        assertFalse(error.message!!.contains("http"), "адреса сессии нет: ${error.message}")
    }

    @Test
    fun `stopped client does not retry`() {
        beginUpload()
        server.enqueue(MockResponse(code = 503))
        assertThrows(IOException::class.java) {
            client(isStopped = { true }).upload(SHA, item(10)) { ByteArrayInputStream(bytes(10)) }
        }
        request() // поиск папки
        request() // начало сессии
        request() // упавший PUT
        noMoreRequests() // ни статуса, ни повтора
    }

    @Test
    fun `zero size file uploads without content range`() {
        beginUpload()
        server.enqueue(MockResponse(code = 201, body = """{"id":"up-1"}"""))
        client().upload(SHA, item(0)) { ByteArrayInputStream(ByteArray(0)) }

        request() // поиск папки
        request() // начало сессии
        val put = request()
        assertEquals("PUT", put.method)
        assertNull(put.headers["Content-Range"], "для нулевого файла Content-Range не ставится")
        assertEquals("0", put.headers["Content-Length"])
        assertEquals(0, put.body!!.size)
        noMoreRequests()
    }

    @Test
    fun `connection abort during body is retried`() {
        val data = bytes(10)
        beginUpload()
        server.enqueue(MockResponse.Builder().onRequestBody(SocketEffect.CloseSocket()).build())
        server.enqueue(MockResponse(code = 308, headers = Headers.headersOf("Range", "bytes=0-6")))
        server.enqueue(MockResponse(code = 201, body = """{"id":"up-1"}"""))
        client().upload(SHA, item(10)) { ByteArrayInputStream(data) }

        request() // поиск папки
        request() // начало сессии
        request() // оборванный PUT
        request() // статус
        val resumed = request()
        assertEquals("bytes 7-9/10", resumed.headers["Content-Range"])
        assertArrayEquals(data.copyOfRange(7, 10), resumed.body!!.toByteArray())
        noMoreRequests()
    }

    // --- exists ---

    @Test
    fun `exists delegates to api`() {
        server.enqueue(MockResponse(code = 200, body = """{"files":[{"id":"f"}]}"""))
        assertTrue(client().exists(SHA))
        server.enqueue(MockResponse(code = 200, body = """{"files":[]}"""))
        assertFalse(client().exists(SHA))
    }
}
