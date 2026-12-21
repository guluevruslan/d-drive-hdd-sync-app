package photosync.core

import java.io.InputStream
import java.security.MessageDigest

object Sha256 {

    private const val BUFFER_SIZE = 8192
    private const val HEX_DIGITS = "0123456789abcdef"

    /** SHA-256 потока как 64 строчных hex. Поток читается до конца, но не закрывается. */
    fun hex(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        val bytes = digest.digest()
        val result = StringBuilder(bytes.size * 2)
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            result.append(HEX_DIGITS[value shr 4])
            result.append(HEX_DIGITS[value and 0xF])
        }
        return result.toString()
    }
}
