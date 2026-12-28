package app.ondara.core.connect.crypto

import java.math.BigInteger
import java.security.MessageDigest

/**
 * Aritmética mínima de la curva NIST P-256 (secp256r1) para SPAKE2: suma, doble, multiplicación escalar con escalera
 * de Montgomery (siempre los mismos pasos por bit), codificación SEC1 sin comprimir y validación de puntos recibidos.
 *
 * La JDK y Android solo exponen ECDH, no la suma de puntos que SPAKE2 necesita; P-256 está en cualquier plataforma
 * (también Web Crypto para una futura app de webOS). Se usa solo al emparejar (cuatro multiplicaciones), así que la
 * forma afín con inversos modulares basta. Los escalares secretos son efímeros y de un solo uso.
 */
object P256 {
    val p = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
    val n = BigInteger("ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551", 16)
    private val a = p.subtract(BigInteger.valueOf(3))
    private val b = BigInteger("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16)
    val G = Point(
        BigInteger("6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296", 16),
        BigInteger("4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5", 16),
    )
    private val THREE = BigInteger.valueOf(3)
    private val SQRT_EXP = p.add(BigInteger.ONE).shiftRight(2)
    const val ENCODED_SIZE = 65
    const val SCALAR_SIZE = 32

    /** Punto afín; [INFINITY] es el neutro (nunca se codifica ni se acepta de fuera). */
    data class Point(val x: BigInteger, val y: BigInteger) {
        val isInfinity: Boolean get() = this === INFINITY

        override fun toString() = if (isInfinity) "P256(∞)" else "P256(${x.toString(16)}, ${y.toString(16)})"
    }

    val INFINITY = Point(BigInteger.ZERO, BigInteger.ZERO)

    fun isOnCurve(point: Point): Boolean {
        if (point.isInfinity) return false
        val (x, y) = point
        if (x.signum() < 0 || x >= p || y.signum() < 0 || y >= p) return false
        return y.multiply(y).mod(p) == rhs(x)
    }

    private fun rhs(x: BigInteger) = x.multiply(x).multiply(x).add(a.multiply(x)).add(b).mod(p)

    fun negate(point: Point): Point = if (point.isInfinity) point else Point(point.x, p.subtract(point.y).mod(p))

    fun add(first: Point, second: Point): Point {
        if (first.isInfinity) return second
        if (second.isInfinity) return first
        if (first.x == second.x) {
            return if (first.y == second.y && first.y.signum() != 0) double(first) else INFINITY
        }
        val lambda = second.y.subtract(first.y).multiply(second.x.subtract(first.x).modInverse(p)).mod(p)
        val x = lambda.multiply(lambda).subtract(first.x).subtract(second.x).mod(p)
        val y = lambda.multiply(first.x.subtract(x)).subtract(first.y).mod(p)
        return Point(x, y)
    }

    fun double(point: Point): Point {
        if (point.isInfinity || point.y.signum() == 0) return INFINITY
        val lambda = THREE.multiply(point.x).multiply(point.x).add(a)
            .multiply(point.y.shiftLeft(1).modInverse(p)).mod(p)
        val x = lambda.multiply(lambda).subtract(point.x.shiftLeft(1)).mod(p)
        val y = lambda.multiply(point.x.subtract(x)).subtract(point.y).mod(p)
        return Point(x, y)
    }

    fun subtract(first: Point, second: Point): Point = add(first, negate(second))

    /** k·P con escalera de Montgomery de 256 pasos fijos (una suma y un doble por bit, sea 0 o 1). */
    fun multiply(point: Point, scalar: BigInteger): Point {
        val k = scalar.mod(n)
        var r0 = INFINITY
        var r1 = point
        for (i in SCALAR_SIZE * 8 - 1 downTo 0) {
            if (k.testBit(i)) {
                r0 = add(r0, r1)
                r1 = double(r1)
            } else {
                r1 = add(r0, r1)
                r0 = double(r0)
            }
        }
        return r0
    }

    /** SEC1 sin comprimir: 0x04 ‖ X (32 bytes) ‖ Y (32 bytes). */
    fun encode(point: Point): ByteArray {
        require(!point.isInfinity) { "El punto en el infinito no se codifica" }
        return byteArrayOf(4) + fixed(point.x) + fixed(point.y)
    }

    /** `null` si no son 65 bytes, no empieza por 0x04 o el punto no está en la curva (P-256 tiene cofactor 1). */
    fun decode(bytes: ByteArray): Point? {
        if (bytes.size != ENCODED_SIZE || bytes[0] != 4.toByte()) return null
        val point = Point(BigInteger(1, bytes.copyOfRange(1, 33)), BigInteger(1, bytes.copyOfRange(33, 65)))
        return point.takeIf(::isOnCurve)
    }

    /** Entero sin signo de 32 bytes, big-endian. */
    fun fixed(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        return when {
            raw.size == SCALAR_SIZE -> raw
            raw.size > SCALAR_SIZE -> raw.copyOfRange(raw.size - SCALAR_SIZE, raw.size)
            else -> ByteArray(SCALAR_SIZE - raw.size) + raw
        }
    }

    /**
     * Punto «sin nada en la manga» a partir de una semilla pública: x = SHA-256(semilla ‖ contador) mod p, el primer
     * contador cuyo x esté en la curva, y con la raíz par. Nadie conoce su logaritmo discreto respecto de [G].
     */
    fun hashToPoint(seed: String): Point {
        for (counter in 0 until 256) {
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(seed.toByteArray(Charsets.UTF_8))
            digest.update(counter.toByte())
            val x = BigInteger(1, digest.digest()).mod(p)
            val y2 = rhs(x)
            var y = y2.modPow(SQRT_EXP, p)
            if (y.multiply(y).mod(p) != y2) continue
            if (y.testBit(0)) y = p.subtract(y)
            return Point(x, y)
        }
        error("Sin punto para la semilla")
    }
}
