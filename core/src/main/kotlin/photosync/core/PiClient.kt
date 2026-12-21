package photosync.core

import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

/** Результат ping: дома, чужой архив, архив недоступен, недоступен сам Pi. */
enum class PingResult { HOME, FOREIGN, UNAVAILABLE, UNREACHABLE }

/** Результат probe без токена: Pi отвечает (с каким archive-id), архив недоступен или Pi не отвечает. */
sealed interface ProbeResult {
    data class Found(val archiveId: String) : ProbeResult
    data object Unavailable : ProbeResult
    data object Unreachable : ProbeResult
}

data class UploadResult(val created: Boolean, val path: String)

/** Ответ сервера с кодом, который не считается успехом. Не IOException: это ответ, а не сбой сети. */
class PiException(val reason: Reason, val code: Int, body: String) :
    Exception("$code: ${body.take(MAX_BODY_IN_MESSAGE)}") {

    enum class Reason { BAD_REQUEST, UNAUTHORIZED, HASH_MISMATCH, UNAVAILABLE, NO_SPACE, SERVER_ERROR }

    companion object {
        fun of(code: Int, body: String): PiException = PiException(reasonFor(code), code, body)

        fun reasonFor(code: Int): Reason = when (code) {
            400 -> Reason.BAD_REQUEST
            401 -> Reason.UNAUTHORIZED
            422 -> Reason.HASH_MISMATCH
            503 -> Reason.UNAVAILABLE
            507 -> Reason.NO_SPACE
            else -> Reason.SERVER_ERROR
        }
    }
}

private const val MAX_BODY_IN_MESSAGE = 200
private const val MAX_PING_BODY = 1024L
private const val MAX_ERROR_BODY = 1024L
private const val HEX = "0123456789ABCDEF"
private val APPLICATION_OCTET_STREAM = "application/octet-stream".toMediaType()

private val UUID_PATTERN =
    Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

/** Клиент для /ping: без перенаправлений и повторов, с таймаутами ping. */
private fun pingClientOf(client: OkHttpClient): OkHttpClient = client.newBuilder()
    .followRedirects(false)
    .followSslRedirects(false)
    .retryOnConnectionFailure(false)
    .connectTimeout(3, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .writeTimeout(60, TimeUnit.SECONDS)
    .callTimeout(5, TimeUnit.SECONDS)
    .build()

/** GET url: код ответа и тело (не больше 1 КБ, без пробелов по краям); null — сбой сети. */
private fun pingOnce(client: OkHttpClient, url: HttpUrl): Pair<Int, String>? {
    val request = Request.Builder().url(url).get().build()
    return try {
        client.newCall(request).execute().use { response ->
            response.code to response.peekBody(MAX_PING_BODY).string().trim()
        }
    } catch (_: IOException) {
        null
    }
}

class PiClient(
    private val config: PiConfig,
    client: OkHttpClient = OkHttpClient(),
) {

    private val http: OkHttpClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    private val pingClient: OkHttpClient = pingClientOf(client)

    /** GET /ping без токена. Тело читается не больше 1 КБ. */
    fun ping(): PingResult {
        val (code, body) = pingOnce(pingClient, url("ping")) ?: return PingResult.UNREACHABLE
        return when (code) {
            200 -> if (body.equals(config.archiveId, ignoreCase = true)) PingResult.HOME else PingResult.FOREIGN
            503 -> PingResult.UNAVAILABLE
            else -> PingResult.UNREACHABLE
        }
    }

    /** HEAD /files/{sha256}: true — файл уже в архиве, false — ещё нет. */
    fun exists(sha256: String): Boolean {
        val request = authorized(url("files", sha256)).head().build()
        return http.newCall(request).execute().use { response ->
            when (response.code) {
                200 -> true
                404 -> false
                else -> throw PiException.of(response.code, response.peekBody(MAX_ERROR_BODY).string())
            }
        }
    }

    /** PUT /files/{sha256}: потоковая загрузка оригинала. */
    fun upload(
        sha256: String,
        name: String,
        modifiedMillis: Long?,
        size: Long,
        open: () -> InputStream,
    ): UploadResult {
        val body = object : RequestBody() {
            override fun contentType() = APPLICATION_OCTET_STREAM

            override fun contentLength(): Long = size

            override fun isOneShot(): Boolean = true

            override fun writeTo(sink: BufferedSink) {
                open().use { sink.writeAll(it.source()) }
            }
        }
        val builder = Request.Builder()
            .url(url("files", sha256))
            .header("Authorization", "Bearer ${config.token}")
            .header("X-File-Name", percentEncode(name))
            .put(body)
        if (modifiedMillis != null) {
            builder.header("X-File-Modified", modifiedMillis.toString())
        }
        return http.newCall(builder.build()).execute().use { response ->
            when (response.code) {
                201 -> UploadResult(created = true, path = response.body.string().trim())
                200 -> UploadResult(created = false, path = response.body.string().trim())
                else -> throw PiException.of(response.code, response.peekBody(MAX_ERROR_BODY).string())
            }
        }
    }

    private fun url(vararg segments: String): HttpUrl {
        var builder = config.baseUrl.newBuilder()
        for (segment in segments) {
            builder = builder.addPathSegment(segment)
        }
        return builder.build()
    }

    private fun authorized(url: HttpUrl): Request.Builder = Request.Builder()
        .url(url)
        .header("Authorization", "Bearer ${config.token}")

    /** Percent-кодировка UTF-8: без изменений только A-Z a-z 0-9 - . _ ~, пробел %20, плюс %2B. */
    private fun percentEncode(value: String): String {
        val result = StringBuilder()
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val b = byte.toInt() and 0xFF
            val char = b.toChar()
            if (char in 'A'..'Z' || char in 'a'..'z' || char in '0'..'9' ||
                char == '-' || char == '.' || char == '_' || char == '~'
            ) {
                result.append(char)
            } else {
                result.append('%').append(HEX[b shr 4]).append(HEX[b and 0xF])
            }
        }
        return result.toString()
    }

    companion object {
        /**
         * GET /ping без токена и без знания archive-id: есть ли Pi по адресу [baseUrl]
         * и в каком он состоянии. Таймауты и запрет перенаправлений — как у [ping].
         */
        fun probe(baseUrl: HttpUrl, client: OkHttpClient = OkHttpClient()): ProbeResult {
            val pingClient = pingClientOf(client)
            val pingUrl = baseUrl.newBuilder().addPathSegment("ping").build()
            val (code, body) = pingOnce(pingClient, pingUrl) ?: return ProbeResult.Unreachable
            return when (code) {
                200 -> if (UUID_PATTERN.matches(body)) ProbeResult.Found(body.lowercase())
                else ProbeResult.Unreachable

                503 -> ProbeResult.Unavailable
                else -> ProbeResult.Unreachable
            }
        }
    }
}
