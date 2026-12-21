package photosync.app.settings

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Шифрует токен доступа к Pi; [decrypt] возвращает null, если расшифровать нельзя. */
interface TokenCipher {
    fun encrypt(text: String): String
    fun decrypt(data: String): String?
}

private const val ANDROID_KEYSTORE = "AndroidKeyStore"
private const val KEY_ALIAS = "photosync-token"
private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val KEY_SIZE_BITS = 256
private const val GCM_TAG_BITS = 128

/**
 * AES-256-GCM через AndroidKeyStore: ключ (псевдоним [KEY_ALIAS]) создаётся при первом
 * encrypt и никогда не покидает устройство. IV Keystore генерирует сам — свой задавать
 * нельзя. Результат: Base64 от байт «длина IV, IV, шифротекст».
 */
class KeystoreTokenCipher : TokenCipher {

    override fun encrypt(text: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, obtainKey())
        val iv = cipher.iv
        val payload = cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        val raw = ByteArray(1 + iv.size + payload.size)
        raw[0] = iv.size.toByte()
        iv.copyInto(raw, 1)
        payload.copyInto(raw, 1 + iv.size)
        return Base64.getEncoder().encodeToString(raw)
    }

    override fun decrypt(data: String): String? {
        return try {
            val key = existingKey() ?: return null
            val raw = Base64.getDecoder().decode(data)
            if (raw.size < 2) return null
            val ivLen = raw[0].toInt() and 0xFF
            if (ivLen == 0 || raw.size <= 1 + ivLen) return null
            val iv = raw.copyOfRange(1, 1 + ivLen)
            val payload = raw.copyOfRange(1 + ivLen, raw.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(payload), Charsets.UTF_8)
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /** Ключ, если уже создан; null — ещё не создавали. */
    private fun existingKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val entry = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        return entry?.secretKey
    }

    /** Создаёт ключ при первом encrypt. */
    private fun obtainKey(): SecretKey {
        existingKey()?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_SIZE_BITS)
                .build(),
        )
        return generator.generateKey()
    }
}
