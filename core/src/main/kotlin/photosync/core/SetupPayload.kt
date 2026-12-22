package photosync.core

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URLDecoder

/** Какое поле данных настройки не прошло проверку. Значения в сообщение не включаются. */
enum class Field { FORMAT, VERSION, ADDRESS, TOKEN, ARCHIVE_ID }

/** Ошибка разбора QR или ручного ввода. В сообщении нет значений, в частности токена. */
class SetupException(val field: Field) : Exception("Некорректные данные настройки: $field")

/**
 * Данные настройки: адрес Pi, токен и запомненный archive-id.
 * Для ручного ввода [archiveId] равен null.
 */
data class SetupPayload(
    val baseUrl: HttpUrl,
    val token: String,
    val archiveId: String?,
) {

    /** Без токена: строка может попасть в лог и на экран. */
    override fun toString(): String = "SetupPayload(baseUrl=$baseUrl, archiveId=$archiveId)"

    companion object {

        private const val QR_PREFIX = "photosync:setup?"
        private const val VERSION_VALUE = "1"
        private const val TOKEN_MIN_LENGTH = 32
        private const val DEFAULT_PORT = 8080
        private val UUID_PATTERN =
            Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

        /**
         * Текст вида `photosync:setup?v=1&url=..&token=..&id=..`.
         * Порядок параметров любой, значения percent-кодированы в UTF-8,
         * `+` остаётся плюсом. Обязательны v, url, token, id; повтор — ошибка,
         * неизвестные параметры игнорируются.
         */
        fun parseQr(text: String): SetupPayload {
            val trimmed = text.trim()
            if (!trimmed.startsWith(QR_PREFIX)) throw SetupException(Field.FORMAT)
            val params = LinkedHashMap<String, String>()
            for (segment in trimmed.substring(QR_PREFIX.length).split('&')) {
                if (segment.isEmpty()) continue
                val eq = segment.indexOf('=')
                val key = if (eq >= 0) segment.substring(0, eq) else segment
                val rawValue = if (eq >= 0) segment.substring(eq + 1) else ""
                if (key.isEmpty()) throw SetupException(Field.FORMAT)
                if (params.containsKey(key)) throw SetupException(Field.FORMAT)
                params[key] = decodeValue(rawValue)
            }
            val version = params["v"] ?: throw SetupException(Field.VERSION)
            if (version != VERSION_VALUE) throw SetupException(Field.VERSION)
            val url = params["url"] ?: throw SetupException(Field.ADDRESS)
            val token = params["token"] ?: throw SetupException(Field.TOKEN)
            val id = params["id"] ?: throw SetupException(Field.ARCHIVE_ID)
            return SetupPayload(parseAddress(url), validateToken(token), validateId(id))
        }

        /** Ручной ввод: archive-id нет, он запоминается после подтверждения. */
        fun fromManual(address: String, token: String): SetupPayload =
            SetupPayload(parseAddress(address), validateToken(token.trim()), archiveId = null)

        /** Percent-кодирование UTF-8, где `+` — просто плюс (не пробел). */
        private fun decodeValue(raw: String): String = try {
            URLDecoder.decode(raw.replace("+", "%2B"), Charsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            throw SetupException(Field.FORMAT)
        }

        /**
         * Адрес Pi: пробелы по краям обрезаются, без схемы добавляется http://
         * и порт 8080, если порт не указан; с указанных схемой порт не добавляется.
         * Допустимы только http/https, корень без пути, query, fragment и userinfo.
         */
        private fun parseAddress(raw: String): HttpUrl {
            var text = raw.trim()
            if (text.isEmpty()) throw SetupException(Field.ADDRESS)
            if (!text.contains("://")) text = withDefaultPort("http://$text")
            val url = text.toHttpUrlOrNull() ?: throw SetupException(Field.ADDRESS)
            if (url.scheme != "http" && url.scheme != "https") throw SetupException(Field.ADDRESS)
            if (url.encodedPath != "/") throw SetupException(Field.ADDRESS)
            if (url.query != null || url.fragment != null) throw SetupException(Field.ADDRESS)
            if (url.username.isNotEmpty() || url.password.isNotEmpty()) throw SetupException(Field.ADDRESS)
            return url
        }

        /** Добавляет :8080 к authority, если в нём нет порта. */
        private fun withDefaultPort(url: String): String {
            val authorityStart = url.indexOf("://") + 3
            var i = authorityStart
            while (i < url.length && url[i] != '/' && url[i] != '?' && url[i] != '#') i++
            val authority = url.substring(authorityStart, i)
            val hasPort = if (authority.startsWith("[")) authority.contains("]:") else authority.contains(':')
            return if (hasPort) url else url.substring(0, i) + ":$DEFAULT_PORT" + url.substring(i)
        }

        /** Не короче 32 символов, только печатные ASCII без пробелов. */
        private fun validateToken(token: String): String {
            if (token.length < TOKEN_MIN_LENGTH) throw SetupException(Field.TOKEN)
            if (token.any { it.code < 0x21 || it.code > 0x7E }) throw SetupException(Field.TOKEN)
            return token
        }

        /** UUID вида 8-4-4-4-12 hex, приводится к нижнему регистру. */
        private fun validateId(id: String): String {
            if (!UUID_PATTERN.matches(id)) throw SetupException(Field.ARCHIVE_ID)
            return id.lowercase()
        }
    }
}
