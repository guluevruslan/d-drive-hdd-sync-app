package photosync.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

/** Доступ к Google Drive: текущий токен и его отзыв при смене. */
interface DriveAuth {
    fun token(): String
    fun invalidate(token: String)
}

private const val MAX_ERROR_BODY = 16L * 1024
private const val FOLDER_NAME = "Photo Sync"
private const val FOLDER_MIME = "application/vnd.google-apps.folder"
private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

/**
 * HTTP к Drive API v3: поиск файла и папки, создание папки,
 * начало resumable-загрузки. Сама передача байтов — в DriveClient (T12).
 */
class DriveApi(
    private val auth: DriveAuth,
    client: OkHttpClient = OkHttpClient(),
    private val apiBase: HttpUrl = "https://www.googleapis.com/".toHttpUrl(),
) {

    internal val http: OkHttpClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private var cachedFolderId: String? = null

    /** true — файл с таким SHA-256 уже лежит в Drive. */
    fun fileExists(sha256: String): Boolean {
        val url = path("drive", "v3", "files").newBuilder()
            .addQueryParameter("q", "appProperties has { key='sha256' and value='$sha256' } and trashed = false")
            .addQueryParameter("fields", "files(id)")
            .addQueryParameter("spaces", "drive")
            .addQueryParameter("pageSize", "1")
            .build()
        val text = call({ token -> get(url, token) }) { it.body.string() }
        return fileIds(text).isNotEmpty()
    }

    /** Идентификатор папки «Photo Sync»: ищется, при отсутствии создаётся, запоминается. */
    fun folderId(): String {
        cachedFolderId?.let { return it }
        val url = path("drive", "v3", "files").newBuilder()
            .addQueryParameter("q", "name = '$FOLDER_NAME' and mimeType = '$FOLDER_MIME' and trashed = false")
            .addQueryParameter("fields", "files(id)")
            .addQueryParameter("spaces", "drive")
            .addQueryParameter("pageSize", "1")
            .addQueryParameter("orderBy", "createdTime")
            .build()
        val found = fileIds(call({ token -> get(url, token) }) { it.body.string() }).firstOrNull()
        val id = found ?: createFolder()
        cachedFolderId = id
        return id
    }

    /** Начало resumable-загрузки: метаданные, родитель, хеш. Адрес сессии — в Location. */
    fun startUpload(sha256: String, item: MediaItem): HttpUrl {
        val url = path("upload", "drive", "v3", "files").newBuilder()
            .addQueryParameter("uploadType", "resumable")
            .addQueryParameter("fields", "id")
            .build()
        val metadata = buildJsonObject {
            put("name", item.name)
            putJsonArray("parents") { add(folderId()) }
            put("modifiedTime", Instant.ofEpochMilli(item.bestTimeMillis).toString())
            putJsonObject("appProperties") { put("sha256", sha256) }
        }.toString()
        val location = call({ token ->
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .header("X-Upload-Content-Type", item.mimeType)
                .header("X-Upload-Content-Length", item.size.toString())
                .post(metadata.toRequestBody(JSON_MEDIA_TYPE))
                .build()
        }) { response ->
            response.header("Location") ?: throw IOException("Drive: нет адреса сессии загрузки")
        }
        return location.toHttpUrlOrNull()
            ?: throw IOException("Drive: некорректный адрес сессии загрузки")
    }

    private fun createFolder(): String {
        val url = path("drive", "v3", "files").newBuilder().addQueryParameter("fields", "id").build()
        val body = buildJsonObject {
            put("name", FOLDER_NAME)
            put("mimeType", FOLDER_MIME)
        }.toString()
        val text = call({ token -> post(url, token, body) }) { it.body.string() }
        val id = (parseObject(text)?.get("id") as? JsonPrimitive)?.content
        if (id.isNullOrEmpty()) throw IOException("Drive: в ответе нет id папки")
        return id
    }

    private fun path(vararg segments: String): HttpUrl {
        var builder = apiBase.newBuilder()
        for (segment in segments) {
            builder = builder.addPathSegment(segment)
        }
        return builder.build()
    }

    private fun get(url: HttpUrl, token: String): Request = Request.Builder()
        .url(url)
        .header("Authorization", "Bearer $token")
        .get()
        .build()

    private fun post(url: HttpUrl, token: String, json: String): Request = Request.Builder()
        .url(url)
        .header("Authorization", "Bearer $token")
        .post(json.toRequestBody(JSON_MEDIA_TYPE))
        .build()

    /**
     * Один запрос к API под текущим токеном. 401: токен отзывается, повтор один,
     * второй 401 — CloudStoppedException. Прочие ошибки мапит [errorFor].
     */
    private fun <T> call(build: (String) -> Request, onSuccess: (Response) -> T): T {
        var token = auth.token()
        var retried = false
        while (true) {
            val response = http.newCall(build(token)).execute()
            if (response.code == 401) {
                response.close()
                if (retried) throw CloudStoppedException("Drive: HTTP 401")
                retried = true
                auth.invalidate(token)
                token = auth.token()
                continue
            }
            return response.use {
                if (it.isSuccessful) onSuccess(it) else throw errorFor(it)
            }
        }
    }

    /** Ошибка ответа: код есть в сообщении, токена и адреса сессии нет. */
    private fun errorFor(response: Response): Exception {
        val code = response.code
        val body = response.peekBody(MAX_ERROR_BODY).string()
        if (code == 403) {
            return when (errorReason(body)) {
                "storageQuotaExceeded" -> CloudStoppedException("нет места в Drive")
                "rateLimitExceeded", "userRateLimitExceeded" -> IOException("Drive: HTTP $code")
                else -> CloudStoppedException("Drive: HTTP $code")
            }
        }
        return IOException("Drive: HTTP $code")
    }

    /** reason из error.errors[].reason; битый JSON — не ошибка, просто причины нет. */
    private fun errorReason(body: String): String? {
        val root = try {
            Json.parseToJsonElement(body) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: return null
        val error = root["error"] as? JsonObject ?: return null
        val errors = error["errors"] as? JsonArray ?: return null
        val first = errors.firstOrNull() as? JsonObject ?: return null
        return (first["reason"] as? JsonPrimitive)?.content
    }

    private fun parseObject(text: String): JsonObject? = try {
        Json.parseToJsonElement(text) as? JsonObject
    } catch (_: Exception) {
        null
    }

    /** ids из files[]; битый ответ — IOException, иначе поиск даст вторую папку. */
    private fun fileIds(text: String): List<String> {
        val root = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: throw IOException("Drive: неожиданный ответ на поиск")
        val files = root["files"] as? JsonArray
            ?: throw IOException("Drive: в ответе на поиск нет files")
        return files.mapNotNull { (it as? JsonObject)?.get("id")?.let { id -> (id as? JsonPrimitive)?.content } }
    }
}
