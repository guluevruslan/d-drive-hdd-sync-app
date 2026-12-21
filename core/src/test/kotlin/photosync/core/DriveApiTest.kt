package photosync.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

private const val TOKEN = "secret-token-value"
private val SHA = "a".repeat(64)

private class FakeAuth : DriveAuth {
    var current: String = TOKEN
        private set
    val invalidated = mutableListOf<String>()

    override fun token(): String = current

    override fun invalidate(token: String) {
        invalidated.add(token)
        current = "$TOKEN-refreshed"
    }
}

class DriveApiTest {

    private lateinit var server: MockWebServer
    private val auth = FakeAuth()

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.close()
    }

    private fun api() = DriveApi(auth, apiBase = server.url("/"))

    private fun item(
        name: String = "IMG_0001.jpg",
        modified: Long = 1_700_000_000_000L,
        mimeType: String = "image/jpeg",
        size: Long = 1234L,
    ) = MediaItem(
        id = 1,
        name = name,
        folder = "/DCIM/Camera",
        size = size,
        modifiedMillis = modified,
        takenMillis = null,
        addedMillis = modified,
        mimeType = mimeType,
    )

    private fun found(id: String) = MockResponse(code = 200, body = """{"files":[{"id":"$id"}]}""")
    private fun none() = MockResponse(code = 200, body = """{"files":[]}""")

    // --- fileExists ---

    @Test
    fun `exists true when file found with exact q`() {
        server.enqueue(found("file-1"))
        assertTrue(api().fileExists(SHA))

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/drive/v3/files", request.url.encodedPath)
        assertEquals("Bearer $TOKEN", request.headers["Authorization"])
        assertEquals(
            "appProperties has { key='sha256' and value='$SHA' } and trashed = false",
            request.url.queryParameter("q"),
        )
        assertEquals("files(id)", request.url.queryParameter("fields"))
        assertEquals("drive", request.url.queryParameter("spaces"))
        assertEquals("1", request.url.queryParameter("pageSize"))
    }

    @Test
    fun `exists false when no files`() {
        server.enqueue(none())
        assertFalse(api().fileExists(SHA))
    }

    // --- folderId ---

    @Test
    fun `folder found by search`() {
        server.enqueue(found("folder-1"))
        assertEquals("folder-1", api().folderId())

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/drive/v3/files", request.url.encodedPath)
        assertEquals(
            "name = 'Photo Sync' and mimeType = 'application/vnd.google-apps.folder' and trashed = false",
            request.url.queryParameter("q"),
        )
        assertEquals("createdTime", request.url.queryParameter("orderBy"))
        assertEquals("Bearer $TOKEN", request.headers["Authorization"])
    }

    @Test
    fun `folder created when missing`() {
        server.enqueue(none())
        server.enqueue(MockResponse(code = 200, body = """{"id":"new-folder"}"""))
        assertEquals("new-folder", api().folderId())
        server.takeRequest()

        val post = server.takeRequest()
        assertEquals("POST", post.method)
        assertEquals("/drive/v3/files", post.url.encodedPath)
        assertEquals("id", post.url.queryParameter("fields"))
        assertEquals("Bearer $TOKEN", post.headers["Authorization"])
        val json = Json.parseToJsonElement(post.body!!.utf8()).jsonObject
        assertEquals("Photo Sync", json["name"]!!.jsonPrimitive.content)
        assertEquals(
            "application/vnd.google-apps.folder",
            json["mimeType"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun `second folderId call makes no requests`() {
        server.enqueue(found("folder-9"))
        val api = api()
        assertEquals("folder-9", api.folderId())
        assertEquals("folder-9", api.folderId())
        server.takeRequest()
        assertNull(server.takeRequest(300, TimeUnit.MILLISECONDS), "второй вызов запроса не делает")
    }

    // --- startUpload ---

    @Test
    fun `startUpload sends metadata headers and returns location`() {
        server.enqueue(found("folder-7"))
        server.enqueue(
            MockResponse(
                code = 200,
                headers = Headers.headersOf("Location", "https://up.example.com/upload/session/abc123"),
                body = """{"id":"upload-1"}""",
            )
        )
        val media = item(name = "фото \"лето\" 100%.jpg", mimeType = "image/heic", size = 42L)
        val session = api().startUpload(SHA, media)
        assertEquals("https://up.example.com/upload/session/abc123", session.toString())

        val request = server.takeRequest() // поиск папки
        assertEquals("/drive/v3/files", request.url.encodedPath)

        val upload = server.takeRequest()
        assertEquals("POST", upload.method)
        assertEquals("/upload/drive/v3/files", upload.url.encodedPath)
        assertEquals("resumable", upload.url.queryParameter("uploadType"))
        assertEquals("id", upload.url.queryParameter("fields"))
        assertEquals("Bearer $TOKEN", upload.headers["Authorization"])
        assertEquals("image/heic", upload.headers["X-Upload-Content-Type"])
        assertEquals("42", upload.headers["X-Upload-Content-Length"])

        val json = Json.parseToJsonElement(upload.body!!.utf8()).jsonObject
        assertEquals("фото \"лето\" 100%.jpg", json["name"]!!.jsonPrimitive.content)
        assertEquals(listOf("folder-7"), json["parents"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(
            Instant.ofEpochMilli(media.bestTimeMillis).toString(),
            json["modifiedTime"]!!.jsonPrimitive.content,
        )
        assertEquals(SHA, json["appProperties"]!!.jsonObject["sha256"]!!.jsonPrimitive.content)
    }

    @Test
    fun `startUpload uses taken time when present`() {
        server.enqueue(found("folder-7"))
        server.enqueue(
            MockResponse(
                code = 200,
                headers = Headers.headersOf("Location", "https://up.example.com/s/1"),
            )
        )
        val media = MediaItem(
            id = 2,
            name = "a.jpg",
            folder = "/DCIM",
            size = 1L,
            modifiedMillis = 1_600_000_000_000L,
            takenMillis = 1_500_000_000_000L,
            addedMillis = 1_600_000_000_000L,
            mimeType = "image/jpeg",
        )
        api().startUpload(SHA, media)
        server.takeRequest()
        val json = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
        assertEquals(
            Instant.ofEpochMilli(1_500_000_000_000L).toString(),
            json["modifiedTime"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun `startUpload without location throws IOException`() {
        server.enqueue(found("folder-7"))
        server.enqueue(MockResponse(code = 200, body = """{"id":"upload-1"}"""))
        assertThrows(IOException::class.java) { api().startUpload(SHA, item()) }
    }

    @Test
    fun `broken search response throws and folder is not created`() {
        server.enqueue(MockResponse(code = 200, body = "<html>oops{"))
        assertThrows(IOException::class.java) { api().folderId() }
        server.takeRequest()
        assertNull(
            server.takeRequest(300, TimeUnit.MILLISECONDS),
            "запроса на создание папки нет",
        )
    }

    @Test
    fun `broken location throws IOException without the address`() {
        server.enqueue(found("folder-7"))
        server.enqueue(
            MockResponse(
                code = 200,
                headers = Headers.headersOf("Location", "no-scheme-here"),
            )
        )
        val error = assertThrows(IOException::class.java) { api().startUpload(SHA, item()) }
        assertFalse(error.message!!.contains("no-scheme-here"), "адреса сессии нет в сообщении")
    }

    // --- ошибки ---

    @Test
    fun `401 is retried once with new token`() {
        server.enqueue(MockResponse(code = 401, body = "expired"))
        server.enqueue(found("file-1"))
        assertTrue(api().fileExists(SHA))

        assertEquals(listOf(TOKEN), auth.invalidated)
        val first = server.takeRequest()
        assertEquals("Bearer $TOKEN", first.headers["Authorization"])
        val second = server.takeRequest()
        assertEquals("Bearer $TOKEN-refreshed", second.headers["Authorization"])
    }

    @Test
    fun `double 401 stops with CloudStoppedException`() {
        server.enqueue(MockResponse(code = 401, body = "expired"))
        server.enqueue(MockResponse(code = 401, body = "expired"))
        val error = assertThrows(CloudStoppedException::class.java) { api().fileExists(SHA) }
        assertEquals(listOf(TOKEN), auth.invalidated)
        assertFalse(error.message!!.contains(TOKEN), "токена нет в сообщении: ${error.message}")
        assertTrue(error.message!!.contains("401"))
    }

    @Test
    fun `storageQuotaExceeded is CloudStoppedException`() {
        server.enqueue(
            MockResponse(
                code = 403,
                body = """{"error":{"code":403,"message":"Quota exceeded","errors":[{"reason":"storageQuotaExceeded","message":"Quota exceeded","domain":"usageLimits"}]}}""",
            )
        )
        val error = assertThrows(CloudStoppedException::class.java) { api().fileExists(SHA) }
        assertTrue(error.message!!.contains("места"), error.message)
        assertFalse(error.message!!.contains(TOKEN))
    }

    @Test
    fun `userRateLimitExceeded is IOException with code`() {
        server.enqueue(
            MockResponse(
                code = 403,
                body = """{"error":{"errors":[{"reason":"userRateLimitExceeded"}]}}""",
            )
        )
        val error = assertThrows(IOException::class.java) { api().fileExists(SHA) }
        assertTrue(error.message!!.contains("403"), error.message)
        assertFalse(error.message!!.contains(TOKEN))
    }

    @Test
    fun `other 403 is CloudStoppedException`() {
        server.enqueue(MockResponse(code = 403, body = """{"error":{"errors":[{"reason":"forbidden"}]}}"""))
        assertThrows(CloudStoppedException::class.java) { api().fileExists(SHA) }
    }

    @Test
    fun `500 is IOException with code and no session url`() {
        server.enqueue(found("folder-7"))
        server.enqueue(
            MockResponse(
                code = 500,
                headers = Headers.headersOf("Location", "https://up.example.com/upload/session/secret"),
                body = "boom",
            )
        )
        val error = assertThrows(IOException::class.java) { api().startUpload(SHA, item()) }
        assertTrue(error.message!!.contains("500"), error.message)
        assertFalse(error.message!!.contains("session"), "адреса сессии нет в сообщении")
        assertFalse(error.message!!.contains(TOKEN))
    }

    @Test
    fun `403 with broken body is CloudStoppedException`() {
        server.enqueue(MockResponse(code = 403, body = "<html>oops{"))
        val error = assertThrows(CloudStoppedException::class.java) { api().fileExists(SHA) }
        assertTrue(error.message!!.contains("403"), error.message)
        assertFalse(error.message!!.contains(TOKEN))
    }

    @Test
    fun `big error body is read at most 16kb`() {
        val reason = "storageQuotaExceeded"
        val big = """{"error":{"errors":[{"reason":"${"x".repeat(20_000)}$reason"}]}}"""
        server.enqueue(MockResponse(code = 403, body = big))
        // причина уезжает за 16 КБ — разбор её не находит, остаётся обычный 403
        val error = assertThrows(CloudStoppedException::class.java) { api().fileExists(SHA) }
        assertTrue(error.message!!.contains("403"), error.message)
        assertFalse(error.message!!.contains(reason), "тело не целиком в сообщении")
    }
}
