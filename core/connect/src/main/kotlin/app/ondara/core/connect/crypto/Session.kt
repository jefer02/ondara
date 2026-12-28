package app.ondara.core.connect.crypto

import java.nio.ByteBuffer
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Autenticación de cada conexión con el secreto del emparejamiento (desafío-respuesta mutuo) y claves de sesión.
 *
 * - La TV manda un desafío aleatorio de 32 bytes (`nonceT`); el teléfono responde con el suyo (`nonceC`) y
 *   `HMAC(K, "auth phone" ‖ tvId ‖ phoneId ‖ nonceT ‖ nonceC)`. La TV contesta con la misma prueba etiquetada "auth tv":
 *   el teléfono también comprueba que habla con el televisor con el que se emparejó.
 * - Claves de sesión: HKDF(K, sal = nonceT ‖ nonceC, "session") → 32 bytes teléfono→TV y 32 bytes TV→teléfono.
 */
object ConnectAuth {
    private const val PHONE = "ondara/connect/1 auth phone"
    private const val TV = "ondara/connect/1 auth tv"
    private const val SESSION = "ondara/connect/1 session"
    const val NONCE_SIZE = 32

    fun phoneProof(key: ByteArray, tvId: String, phoneId: String, tvNonce: ByteArray, phoneNonce: ByteArray) =
        Kdf.hmac(key, Kdf.lengthPrefixed(PHONE.utf8(), tvId.utf8(), phoneId.utf8(), tvNonce, phoneNonce))

    fun tvProof(key: ByteArray, tvId: String, phoneId: String, tvNonce: ByteArray, phoneNonce: ByteArray) =
        Kdf.hmac(key, Kdf.lengthPrefixed(TV.utf8(), tvId.utf8(), phoneId.utf8(), tvNonce, phoneNonce))

    /** Claves de cada sentido. Cada conexión tiene las suyas: lo capturado en otra no sirve. */
    fun sessionKeys(key: ByteArray, tvNonce: ByteArray, phoneNonce: ByteArray): SessionKeys {
        val okm = Kdf.hkdf(key, tvNonce + phoneNonce, SESSION.utf8(), 64)
        return SessionKeys(phoneToTv = okm.copyOfRange(0, 32), tvToPhone = okm.copyOfRange(32, 64))
    }
}

class SessionKeys(val phoneToTv: ByteArray, val tvToPhone: ByteArray) {
    fun forPhone() = SessionCipher(sendKey = phoneToTv, receiveKey = tvToPhone)
    fun forTv() = SessionCipher(sendKey = tvToPhone, receiveKey = phoneToTv)
}

/**
 * Canal cifrado de una conexión (una clave para mandar y otra para recibir): AES-256-GCM con nonce = 4 bytes a cero ‖ número de secuencia (8 bytes). El número viaja en
 * claro delante del cifrado y debe ser exactamente el siguiente: un mensaje repetido, reordenado o alterado se rechaza.
 * Cada sentido tiene su propia clave, así que nunca se repite un par clave-nonce.
 */
class SessionCipher(sendKey: ByteArray, receiveKey: ByteArray) {
    private val sendSpec = SecretKeySpec(sendKey.copyOf(), "AES")
    private val receiveSpec = SecretKeySpec(receiveKey.copyOf(), "AES")
    private var sendSeq = 0L
    private var receiveSeq = 0L

    /** Seguro entre hilos: asigna el número y cifra en un solo paso. */
    @Synchronized
    fun seal(plain: ByteArray): ByteArray {
        val seq = sendSeq++
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, sendSpec, GCMParameterSpec(TAG_BITS, nonce(seq)))
        cipher.updateAAD(AAD)
        val sealed = cipher.doFinal(plain)
        return ByteBuffer.allocate(SEQ_SIZE + sealed.size).putLong(seq).put(sealed).array()
    }

    /** `null` si no es el número esperado o la etiqueta no cuadra (manipulado, repetido o de otra sesión). */
    @Synchronized
    fun open(frame: ByteArray): ByteArray? {
        if (frame.size < SEQ_SIZE + TAG_BITS / 8) return null
        val seq = ByteBuffer.wrap(frame, 0, SEQ_SIZE).long
        if (seq != receiveSeq) return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, receiveSpec, GCMParameterSpec(TAG_BITS, nonce(seq)))
        cipher.updateAAD(AAD)
        val plain = try {
            cipher.doFinal(frame, SEQ_SIZE, frame.size - SEQ_SIZE)
        } catch (_: AEADBadTagException) {
            return null
        }
        receiveSeq++
        return plain
    }

    private fun nonce(seq: Long) = ByteBuffer.allocate(NONCE_SIZE).putInt(0).putLong(seq).array()

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
        private const val NONCE_SIZE = 12
        const val SEQ_SIZE = 8
        val AAD = "ondara/connect/1".utf8()
        const val OVERHEAD = SEQ_SIZE + TAG_BITS / 8
    }
}
