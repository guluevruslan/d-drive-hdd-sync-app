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

    private val pingClient: OkHttpClient = http.newBuilder()
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    /** GET /ping без токена. Тело читается не больше 1 КБ. */
    fun ping(): PingResult {
        val request = Request.Builder().url(url("ping")).get().build()
        return try {
            pingClient.newCall(request).execute().use { response ->
                when (response.code) {
                    200 -> {
                        val id = response.peekBody(MAX_PING_BODY).string().trim()
                        if (id.equals(config.archiveId, ignoreCase = true)) PingResult.HOME else PingResult.FOREIGN
                    }

                    503 -> PingResult.UNAVAILABLE
                    else -> PingResult.UNREACHABLE
                }
            }
        } catch (_: IOException) {
            PingResult.UNREACHABLE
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
}
