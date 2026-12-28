package app.ondara.core.connect.crypto

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom

/**
 * SPAKE2 (RFC 9382) sobre P-256 con SHA-256, HKDF y HMAC, para emparejar con el código de 6 dígitos que muestra la TV.
 *
 * Por qué un PAKE: con un intercambio Diffie-Hellman normal confirmado con el código, un atacante activo en la red
 * podría probar el millón de códigos sin conexión con la confirmación capturada. En SPAKE2 cada intento en línea
 * comprueba **un solo** código y no deja nada que probar después; la TV cuenta los fallos y bloquea.
 *
 * Papeles: A = teléfono (manda T = x·G + w·M), B = televisor (manda S = y·G + w·N). Las identidades son los ids
 * aleatorios de cada aparato. M y N salen de [P256.hashToPoint] con semillas públicas.
 */
class Spake2 private constructor(
    private val role: Role,
    private val phoneId: String,
    private val tvId: String,
    private val w: BigInteger,
    private val secret: BigInteger,
) {
    enum class Role { PHONE, TV }

    /** Mensaje propio (punto SEC1 de 65 bytes): T si es el teléfono, S si es la TV. */
    val message: ByteArray = P256.encode(
        P256.add(P256.multiply(P256.G, secret), P256.multiply(if (role == Role.PHONE) M else N, w)),
    )

    /**
     * Resultado con el mensaje del otro. `null` si no es un punto válido de la curva o da el neutro (se aborta sin
     * gastar nada: cuenta como intento fallido para quien lo reciba).
     */
    fun finish(peerMessage: ByteArray): Result? {
        val peer = P256.decode(peerMessage) ?: return null
        val blind = P256.multiply(if (role == Role.PHONE) N else M, w)
        val k = P256.multiply(P256.subtract(peer, blind), secret)
        if (k.isInfinity) return null
        val t = if (role == Role.PHONE) message else peerMessage
        val s = if (role == Role.PHONE) peerMessage else message
        val transcript = transcript(phoneId.utf8(), tvId.utf8(), t, s, P256.encode(k), P256.fixed(w))
        val hash = Kdf.sha256(transcript)
        val ke = hash.copyOfRange(0, 16)
        val ka = hash.copyOfRange(16, 32)
        val kc = Kdf.hkdf(ka, ByteArray(0), "ConfirmationKeys".utf8(), 32)
        val confirmPhone = Kdf.hmac(kc.copyOfRange(0, 16), transcript)
        val confirmTv = Kdf.hmac(kc.copyOfRange(16, 32), transcript)
        val pairingKey = Kdf.hkdf(ke, ByteArray(0), PAIRING_INFO.utf8(), PAIRING_KEY_SIZE)
        return if (role == Role.PHONE) Result(pairingKey, confirmPhone, confirmTv) else Result(pairingKey, confirmTv, confirmPhone)
    }

    /** [pairingKey]: secreto de 32 bytes que se guarda en ambos lados. Solo se guarda si la confirmación del otro vale. */
    class Result(val pairingKey: ByteArray, val ownConfirmation: ByteArray, private val expectedPeer: ByteArray) {
        fun verifyPeer(confirmation: ByteArray): Boolean = Kdf.equal(confirmation, expectedPeer)
    }

    companion object {
        const val CODE_LENGTH = 6
        const val PAIRING_KEY_SIZE = 32
        const val PIN_LABEL = "ondara/connect/1 pin:"
        const val PAIRING_INFO = "ondara/connect/1 pairing key"
        const val SEED_M = "ondara/connect/1 M"
        const val SEED_N = "ondara/connect/1 N"

        val M: P256.Point by lazy { P256.hashToPoint(SEED_M) }
        val N: P256.Point by lazy { P256.hashToPoint(SEED_N) }

        fun phone(code: String, phoneId: String, tvId: String, random: SecureRandom = Kdf.secureRandom) =
            Spake2(Role.PHONE, phoneId, tvId, passwordScalar(code), randomScalar(random))

        fun tv(code: String, phoneId: String, tvId: String, random: SecureRandom = Kdf.secureRandom) =
            Spake2(Role.TV, phoneId, tvId, passwordScalar(code), randomScalar(random))

        /** Solo pruebas y vectores del documento: escalar efímero fijo. */
        internal fun withScalar(role: Role, code: String, phoneId: String, tvId: String, scalar: BigInteger) =
            Spake2(role, phoneId, tvId, passwordScalar(code), scalar)

        /** w = SHA-256("ondara/connect/1 pin:" ‖ código) mod n. */
        fun passwordScalar(code: String): BigInteger {
            require(isValidCode(code)) { "Código inválido" }
            return BigInteger(1, Kdf.sha256((PIN_LABEL + code).utf8())).mod(P256.n)
        }

        fun isValidCode(code: String) = code.length == CODE_LENGTH && code.all { it in '0'..'9' }

        private fun randomScalar(random: SecureRandom): BigInteger {
            while (true) {
                val candidate = BigInteger(1, Kdf.random(P256.SCALAR_SIZE, random))
                if (candidate.signum() > 0 && candidate < P256.n) return candidate
            }
        }

        /** Transcripción de RFC 9382: cada parte precedida de su longitud en 8 bytes little-endian. */
        internal fun transcript(vararg parts: ByteArray): ByteArray {
            val buffer = ByteBuffer.allocate(parts.sumOf { it.size + 8 }).order(ByteOrder.LITTLE_ENDIAN)
            parts.forEach { buffer.putLong(it.size.toLong()).put(it) }
            return buffer.array()
        }
    }
}
