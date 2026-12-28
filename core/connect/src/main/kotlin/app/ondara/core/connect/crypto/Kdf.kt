package app.ondara.core.connect.crypto

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** SHA-256, HMAC-SHA256 y HKDF-SHA256 (RFC 5869) con la JDK. Disponibles igual en Android 8+ y en Web Crypto. */
object Kdf {
    const val HASH_SIZE = 32

    fun sha256(vararg parts: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        parts.forEach(digest::update)
        return digest.digest()
    }

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(if (key.isEmpty()) ByteArray(HASH_SIZE) else key, "HmacSHA256"))
        parts.forEach(mac::update)
        return mac.doFinal()
    }

    /** HKDF-SHA256: extracción con [salt] (vacía = 32 ceros) y expansión con [info] hasta [length] bytes. */
    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..HASH_SIZE * 255)
        val prk = hmac(salt, ikm)
        val out = ByteArray(length)
        var previous = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            previous = hmac(prk, previous, info, byteArrayOf(counter.toByte()))
            val take = minOf(previous.size, length - offset)
            previous.copyInto(out, offset, 0, take)
            offset += take
            counter++
        }
        return out
    }

    /** Comparación en tiempo constante (no revela cuántos bytes coinciden). */
    fun equal(first: ByteArray, second: ByteArray): Boolean = MessageDigest.isEqual(first, second)

    /** Concatenación sin ambigüedad: cada parte va precedida de su longitud en 4 bytes big-endian. */
    fun lengthPrefixed(vararg parts: ByteArray): ByteArray {
        val buffer = ByteBuffer.allocate(parts.sumOf { it.size + 4 })
        parts.forEach { buffer.putInt(it.size).put(it) }
        return buffer.array()
    }

    fun random(size: Int, random: SecureRandom = secureRandom): ByteArray = ByteArray(size).also(random::nextBytes)

    internal val secureRandom: SecureRandom by lazy { SecureRandom() }
}

internal fun String.utf8(): ByteArray = toByteArray(Charsets.UTF_8)
