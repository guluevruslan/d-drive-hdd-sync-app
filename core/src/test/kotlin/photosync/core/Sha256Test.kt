package photosync.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.security.MessageDigest

class Sha256Test {

    @Test
    fun `empty stream`() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            Sha256.hex(ByteArrayInputStream(ByteArray(0))),
        )
    }

    @Test
    fun `abc`() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Sha256.hex(ByteArrayInputStream("abc".toByteArray())),
        )
    }

    @Test
    fun `stream larger than buffer`() {
        val data = ByteArray(200_000) { (it % 251).toByte() }
        assertEquals(expectedHex(data), Sha256.hex(ByteArrayInputStream(data)))
    }

    @Test
    fun `stream delivered in chunks of 1 to 7 bytes`() {
        val data = ByteArray(500) { (it % 251).toByte() }
        assertEquals(expectedHex(data), Sha256.hex(ChunkedInputStream(data)))
    }

    @Test
    fun `stream is not closed`() {
        val stream = TrackingInputStream(ByteArray(16) { 1 })
        Sha256.hex(stream)
        assertFalse(stream.closed, "поток не должен закрываться")
    }

    private fun expectedHex(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(data)
            .joinToString("") { "%02x".format(it) }

    /** Отдаёт данные кусками по 1–7 байт за один read. */
    private class ChunkedInputStream(private val data: ByteArray) : InputStream() {
        private var position = 0
        private var nextChunk = 1

        override fun read(): Int {
            if (position >= data.size) return -1
            return data[position++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (position >= data.size) return -1
            if (len == 0) return 0
            val chunk = minOf(nextChunk, len, data.size - position)
            System.arraycopy(data, position, b, off, chunk)
            position += chunk
            nextChunk = if (nextChunk >= 7) 1 else nextChunk + 1
            return chunk
        }
    }

    private class TrackingInputStream(data: ByteArray) : ByteArrayInputStream(data) {
        var closed = false
            private set

        override fun close() {
            closed = true
            super.close()
        }
    }
}
