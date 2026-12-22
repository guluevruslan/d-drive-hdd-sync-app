package photosync.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SetupPayloadTest {

    private val token = "tok_0123456789abcdefghijklmnopqrstuv"
    private val id = "01234567-89ab-cdef-0123-456789abcdef"

    private fun qr(vararg params: Pair<String, String>): String =
        "photosync:setup?" + params.joinToString("&") { (key, value) -> "$key=$value" }

    private fun assertField(expected: Field, block: () -> Unit) {
        val exception = assertThrows(SetupException::class.java) { block() }
        assertEquals(expected, exception.field)
    }

    // --- QR ---

    @Test
    fun `valid qr in default order`() {
        val payload = SetupPayload.parseQr(
            qr(
                "v" to "1",
                "url" to "http%3A%2F%2F192.168.1.5%3A8080",
                "token" to token,
                "id" to id,
            ),
        )
        assertEquals("http://192.168.1.5:8080/", payload.baseUrl.toString())
        assertEquals(token, payload.token)
        assertEquals(id, payload.archiveId)
    }

    @Test
    fun `valid qr with different order percent encoding and unknown parameter`() {
        val payload = SetupPayload.parseQr(
            "photosync:setup?id=$id&extra=ignored&token=${token.replace("_", "%5F")}" +
                "&url=http%3A%2F%2Fpi.local%3A8080&v=1",
        )
        assertEquals("http://pi.local:8080/", payload.baseUrl.toString())
        assertEquals(token, payload.token)
        assertEquals(id, payload.archiveId)
    }

    @Test
    fun `plus in token stays plus`() {
        val plusToken = "plus+token-0123456789-0123456789"
        val raw = SetupPayload.parseQr(
            qr("v" to "1", "url" to "http://pi.local:8080", "token" to plusToken, "id" to id),
        )
        assertEquals(plusToken, raw.token)
        val encoded = SetupPayload.parseQr(
            qr(
                "v" to "1",
                "url" to "http://pi.local:8080",
                "token" to "plus%2Btoken-0123456789-0123456789",
                "id" to id,
            ),
        )
        assertEquals(plusToken, encoded.token)
    }

    @Test
    fun `archive id is lowercased`() {
        val upper = "01234567-89AB-CDEF-0123-456789ABCDEF"
        val payload = SetupPayload.parseQr(
            qr("v" to "1", "url" to "http://pi.local:8080", "token" to token, "id" to upper),
        )
        assertEquals(id, payload.archiveId)
    }

    @Test
    fun `qr with surrounding whitespace is accepted`() {
        val base = qr("v" to "1", "url" to "http://pi.local:8080", "token" to token, "id" to id)
        val expected = SetupPayload.parseQr(base)
        for (ws in listOf("\n", "\r\n", " ", "\t", " \r\n\t")) {
            val payload = SetupPayload.parseQr(ws + base + ws)
            assertEquals(expected, payload)
        }
    }

    @Test
    fun `qr with newline inside id is rejected`() {
        assertField(Field.ARCHIVE_ID) {
            SetupPayload.parseQr(qr("v" to "1", "url" to "http://pi.local:8080", "token" to token, "id" to "$id%0A"))
        }
        assertField(Field.ARCHIVE_ID) {
            SetupPayload.parseQr(
                qr("id" to "$id ", "v" to "1", "url" to "http://pi.local:8080", "token" to token),
            )
        }
        assertField(Field.ARCHIVE_ID) {
            SetupPayload.parseQr(
                qr("v" to "1", "url" to "http://pi.local:8080", "token" to token, "id" to "${id.substring(0, 8)} ${id.substring(8)}"),
            )
        }
    }

    // --- ошибки QR ---

    @Test
    fun `qr without setup prefix`() {
        assertField(Field.FORMAT) {
            SetupPayload.parseQr("https://pi.local/setup?v=1&url=x&token=$token&id=$id")
        }
    }

    @Test
    fun `broken percent code`() {
        assertField(Field.FORMAT) {
            SetupPayload.parseQr(qr("v" to "1", "url" to "http%3A%2F%2", "token" to token, "id" to id))
        }
    }

    @Test
    fun `broken percent hex digits`() {
        assertField(Field.FORMAT) {
            SetupPayload.parseQr(qr("v" to "1", "url" to "%zz", "token" to token, "id" to id))
        }
    }

    @Test
    fun `duplicate parameter`() {
        assertField(Field.FORMAT) {
            SetupPayload.parseQr("photosync:setup?v=1&v=1&url=http://pi.local:8080&token=$token&id=$id")
        }
    }

    @Test
    fun `missing version`() {
        assertField(Field.VERSION) {
            SetupPayload.parseQr(qr("url" to "http://pi.local:8080", "token" to token, "id" to id))
        }
    }

    @Test
    fun `wrong version`() {
        assertField(Field.VERSION) {
            SetupPayload.parseQr(qr("v" to "2", "url" to "http://pi.local:8080", "token" to token, "id" to id))
        }
    }

    @Test
    fun `missing url`() {
        assertField(Field.ADDRESS) { SetupPayload.parseQr(qr("v" to "1", "token" to token, "id" to id)) }
    }

    @Test
    fun `empty url`() {
        assertField(Field.ADDRESS) { SetupPayload.parseQr(qr("v" to "1", "url" to "", "token" to token, "id" to id)) }
    }

    @Test
    fun `url with path`() {
        assertField(Field.ADDRESS) {
            SetupPayload.parseQr(
                qr("v" to "1", "url" to "http%3A%2F%2Fpi.local%2Fphotos", "token" to token, "id" to id),
            )
        }
    }

    @Test
    fun `url with query`() {
        assertField(Field.ADDRESS) {
            SetupPayload.parseQr(
                qr("v" to "1", "url" to "http%3A%2F%2Fpi.local%3Fx%3D1", "token" to token, "id" to id),
            )
        }
    }

    @Test
    fun `url with fragment`() {
        assertField(Field.ADDRESS) {
            SetupPayload.parseQr(
                qr("v" to "1", "url" to "http%3A%2F%2Fpi.local%23frag", "token" to token, "id" to id),
            )
        }
    }

    @Test
    fun `url with userinfo`() {
        assertField(Field.ADDRESS) {
            SetupPayload.parseQr(
                qr("v" to "1", "url" to "http%3A%2F%2Fuser%40pi.local", "token" to token, "id" to id),
            )
        }
    }

    @Test
    fun `url with ftp scheme`() {
        assertField(Field.ADDRESS) {
            SetupPayload.parseQr(qr("v" to "1", "url" to "ftp%3A%2F%2Fpi.local", "token" to token, "id" to id))
        }
    }

    @Test
    fun `missing token`() {
        assertField(Field.TOKEN) {
            SetupPayload.parseQr(qr("v" to "1", "url" to "http://pi.local:8080", "id" to id))
        }
    }

    @Test
    fun `short token`() {
        assertField(Field.TOKEN) {
            SetupPayload.parseQr(qr("v" to "1", "url" to "http://pi.local:8080", "token" to "abc", "id" to id))
        }
    }

    @Test
    fun `token with space`() {
        assertField(Field.TOKEN) {
            SetupPayload.parseQr(
                qr(
                    "v" to "1",
                    "url" to "http://pi.local:8080",
                    "token" to "0123456789012345678901234567890%20x",
                    "id" to id,
                ),
            )
        }
    }

    @Test
    fun `token with non-ascii`() {
        assertField(Field.TOKEN) {
            SetupPayload.parseQr(
                qr(
                    "v" to "1",
                    "url" to "http://pi.local:8080",
                    "token" to "0123456789012345678901234567890é",
                    "id" to id,
                ),
            )
        }
    }

    @Test
    fun `missing id`() {
        assertField(Field.ARCHIVE_ID) {
            SetupPayload.parseQr(qr("v" to "1", "url" to "http://pi.local:8080", "token" to token))
        }
    }

    @Test
    fun `bad id`() {
        assertField(Field.ARCHIVE_ID) {
            SetupPayload.parseQr(
                qr("v" to "1", "url" to "http://pi.local:8080", "token" to token, "id" to "not-a-uuid"),
            )
        }
    }

    // --- ручной ввод ---

    @Test
    fun `manual ip without scheme`() {
        val payload = SetupPayload.fromManual("192.168.1.5", token)
        assertEquals("http://192.168.1.5:8080/", payload.baseUrl.toString())
        assertEquals(token, payload.token)
        assertNull(payload.archiveId)
    }

    @Test
    fun `manual ip with port`() {
        val payload = SetupPayload.fromManual("192.168.1.5:9090", token)
        assertEquals("http://192.168.1.5:9090/", payload.baseUrl.toString())
    }

    @Test
    fun `manual http without port`() {
        val payload = SetupPayload.fromManual("http://192.168.1.5", token)
        assertEquals("http://192.168.1.5/", payload.baseUrl.toString())
    }

    @Test
    fun `manual https without port`() {
        val payload = SetupPayload.fromManual("https://pi.local", token)
        assertEquals("https://pi.local/", payload.baseUrl.toString())
    }

    @Test
    fun `manual hostname`() {
        val payload = SetupPayload.fromManual("pi.local", token)
        assertEquals("http://pi.local:8080/", payload.baseUrl.toString())
    }

    @Test
    fun `manual surrounding spaces`() {
        val payload = SetupPayload.fromManual("  pi.local  ", " $token ")
        assertEquals("http://pi.local:8080/", payload.baseUrl.toString())
        assertEquals(token, payload.token)
    }

    @Test
    fun `manual path is rejected`() {
        assertField(Field.ADDRESS) { SetupPayload.fromManual("192.168.1.5/photos", token) }
    }

    @Test
    fun `manual empty string`() {
        assertField(Field.ADDRESS) { SetupPayload.fromManual("   ", token) }
    }

    @Test
    fun `manual short token`() {
        assertField(Field.TOKEN) { SetupPayload.fromManual("pi.local", "abc") }
    }

    // --- токен не утекает ---

    @Test
    fun `token is not in toString`() {
        val payload = SetupPayload.parseQr(
            qr("v" to "1", "url" to "http://pi.local:8080", "token" to token, "id" to id),
        )
        assertFalse(payload.toString().contains(token))
        assertTrue(payload.toString().contains("http://pi.local:8080/"))
        assertTrue(payload.toString().contains(id))
    }

    @Test
    fun `token is not in error messages`() {
        val shortToken = "short-token-value"
        val short = assertThrows(SetupException::class.java) { SetupPayload.fromManual("pi.local", shortToken) }
        assertFalse(short.message!!.contains(shortToken))

        val spacedToken = "0123456789012345678901234567890 x"
        val spaced = assertThrows(SetupException::class.java) { SetupPayload.fromManual("pi.local", spacedToken) }
        assertFalse(spaced.message!!.contains(spacedToken))
    }
}
