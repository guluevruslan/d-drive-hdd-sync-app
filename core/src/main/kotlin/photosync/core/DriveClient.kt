package photosync.core

import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source
import java.io.IOException
import java.io.InputStream

private const val MAX_RETRIES = 3
private val APPLICATION_OCTET_STREAM = "application/octet-stream".toMediaType()
private val EMPTY_BODY = ByteArray(0).toRequestBody(APPLICATION_OCTET_STREAM)

/** Ответ на PUT с кодом: 5xx повторяется, 4xx — нет. */
private class PutHttpException(val code: Int) : IOException("Drive: HTTP $code")

/**
 * Google Drive как цель синхронизации: exists через [DriveApi],
 * upload — resumable-сессия и потоковая передача байтов с продолжением после сбоев.
 *
 * Схема продолжения: PUT упал (сеть или 5xx) — до 3 раз пауза, запрос статуса
 * (PUT с Content-Range `bytes` звёздочка-`size`), по 308 докачка с принятым смещения.
 */
class DriveClient(
    private val api: DriveApi,
    private val isStopped: () -> Boolean = { false },
    private val retryDelayMillis: Long = 2000,
) : CloudTarget {

    override fun exists(sha256: String): Boolean = api.fileExists(sha256)

    override fun upload(sha256: String, item: MediaItem, open: () -> InputStream) {
        val session = api.startUpload(sha256, item)
        val size = item.size
        var offset = 0L
        var resumed = false
        var retries = 0
        while (true) {
            try {
                put(session, size, offset, resumed, open)
                return
            } catch (e: IOException) {
                if (!retryable(e) || retries >= MAX_RETRIES) throw e
                if (isStopped()) throw e
                retries++
                if (retryDelayMillis > 0) Thread.sleep(retryDelayMillis)
                api.http.newCall(statusRequest(session, size)).execute().use { response ->
                    when (response.code) {
                        200, 201 -> return
                        308 -> {
                            offset = accepted(response)
                            resumed = true
                            if (offset >= size) return
                        }

                        else -> throw IOException("Drive: HTTP ${response.code}")
                    }
                }
            }
        }
    }

    private fun retryable(e: IOException): Boolean = e !is PutHttpException || e.code >= 500

    /**
     * PUT на адрес сессии: без Authorization, тело — байты файла от offset до конца.
     * Content-Range ставится только при докачке ([resumed]) и только для непустого файла.
     */
    private fun put(session: HttpUrl, size: Long, offset: Long, resumed: Boolean, open: () -> InputStream) {
        val body = object : RequestBody() {
            override fun contentType() = APPLICATION_OCTET_STREAM

            override fun contentLength(): Long = size - offset

            override fun isOneShot(): Boolean = true

            override fun writeTo(sink: BufferedSink) {
                open().use { input ->
                    skipFully(input, offset)
                    sink.writeAll(input.source())
                }
            }
        }
        val builder = Request.Builder().url(session).put(body)
        if (resumed && size > 0) {
            builder.header("Content-Range", "bytes $offset-${size - 1}/$size")
        }
        api.http.newCall(builder.build()).execute().use { response ->
            if (response.code != 200 && response.code != 201) throw PutHttpException(response.code)
        }
    }

    /** Запрос статуса: PUT с пустым телом и Content-Range вида bytes звёздочка-size. */
    private fun statusRequest(session: HttpUrl, size: Long): Request {
        val builder = Request.Builder().url(session).put(EMPTY_BODY)
        if (size > 0) {
            builder.header("Content-Range", "bytes */$size")
        }
        return builder.build()
    }

    /** Принято байт по заголовку Range `bytes=0-<последний>`; нет заголовка — 0. */
    private fun accepted(response: Response): Long {
        val range = response.header("Range") ?: return 0
        val last = range.substringAfterLast('-').toLongOrNull() ?: return 0
        return last + 1
    }

    private fun skipFully(input: InputStream, count: Long) {
        var remaining = count
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
                continue
            }
            if (input.read() == -1) return
            remaining--
        }
    }
}
