package app.ondara.core.connect

import app.ondara.core.connect.crypto.ConnectAuth
import app.ondara.core.connect.crypto.Kdf
import app.ondara.core.connect.crypto.P256
import app.ondara.core.connect.crypto.SessionCipher
import app.ondara.core.connect.crypto.Spake2
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import javax.crypto.KeyAgreement
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Vectores calculados con una implementación independiente en Python (también en docs/connect/PROTOCOLO.md): si
 * Kotlin y Python coinciden, la app de webOS tiene contra qué comprobarse.
 */
class CryptoTest {
    private val phoneId = "0123456789abcdef0123456789abcdef"
    private val tvId = "fedcba9876543210fedcba9876543210"
    private fun bytes(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    private fun scalar(seed: String) = BigInteger(1, Kdf.sha256(seed.toByteArray())).mod(P256.n)

    @Test fun laCurvaEsP256() {
        assertTrue(P256.isOnCurve(P256.G))
        assertTrue(P256.multiply(P256.G, P256.n).isInfinity)
        assertEquals(P256.G, P256.multiply(P256.G, P256.n.add(BigInteger.ONE)))
        assertEquals(P256.double(P256.G), P256.add(P256.G, P256.G))
        assertTrue(P256.add(P256.G, P256.negate(P256.G)).isInfinity)
    }

    @Test fun coincideConElEcdhDeLaJdk() {
        val generator = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        val a = generator.generateKeyPair()
        val b = generator.generateKeyPair()
        val aPrivate = (a.private as ECPrivateKey).s
        val bPublic = (b.public as ECPublicKey).w
        val aPublic = (a.public as ECPublicKey).w
        assertEquals(P256.Point(aPublic.affineX, aPublic.affineY), P256.multiply(P256.G, aPrivate))
        val jdk = KeyAgreement.getInstance("ECDH").apply {
            init(a.private)
            doPhase(b.public, true)
        }.generateSecret()
        val ours = P256.multiply(P256.Point(bPublic.affineX, bPublic.affineY), aPrivate)
        assertArrayEquals(jdk, P256.fixed(ours.x))
    }

    @Test fun puntosMyNPublicados() {
        assertEquals(
            "0464cc31cad86d5073e91a436551bf8c43efbbb8d65852b2f3dd4dea9d893bcace8d692c3075f5e7a940bd62d74bd50383295aca9929a01485f9df8304b7b9f97e",
            P256.encode(Spake2.M).hex(),
        )
        assertEquals(
            "04edb5ec8b81017cf4ae9fcfc36fb2a102fefe507c19f68df97672875e7514acd07bb42dffd29699909f7c8d12de457b82e90fd9530d4734cbdfbd533a98c05d9a",
            P256.encode(Spake2.N).hex(),
        )
    }

    @Test fun vectoresDeSpake2() {
        val phone = Spake2.withScalar(Spake2.Role.PHONE, "123456", phoneId, tvId, scalar("x"))
        val tv = Spake2.withScalar(Spake2.Role.TV, "123456", phoneId, tvId, scalar("y"))
        assertEquals("0e0fbd1eb3d87b1e91924c3280b9344d45b4859396041cd949cc3c517be580de", P256.fixed(Spake2.passwordScalar("123456")).hex())
        assertEquals(
            "04f043d73c0afe51bd9aa2490f883b4a0eb0a7df55bcfb657ce6d860aad0add81e0651fda1833cf3eab64c2dc0c4b08d59f27c43c190cb664590e4546f5bdf2a84",
            phone.message.hex(),
        )
        assertEquals(
            "0422ddb1c967009e121003d1550f30a79c6421a43aaba59005f8f8b944a26aa5196df718dfc28ed3974793e5a35e4766fd381d45ff09abbe6647a30563847011e9",
            tv.message.hex(),
        )
        val phoneResult = phone.finish(tv.message)!!
        val tvResult = tv.finish(phone.message)!!
        assertEquals("2561479949e8c494fa68b8560a1f0aafcf241ecfe5f086a9bd287c6fe67c9ee9", phoneResult.ownConfirmation.hex())
        assertEquals("765c39d23b4d1ba23470b675b76162876747df417926de2e8404823d5b73087c", tvResult.ownConfirmation.hex())
        assertEquals("83e4c9d92eb26eeb6ceca43c6aa933c29affb3e83ced5d5cbc345e67b5ffab82", phoneResult.pairingKey.hex())
        assertArrayEquals(phoneResult.pairingKey, tvResult.pairingKey)
        assertTrue(phoneResult.verifyPeer(tvResult.ownConfirmation))
        assertTrue(tvResult.verifyPeer(phoneResult.ownConfirmation))
    }

    @Test fun conOtroCodigoNadieConfirma() {
        val phone = Spake2.phone("123456", phoneId, tvId)
        val tv = Spake2.tv("123457", phoneId, tvId)
        val phoneResult = phone.finish(tv.message)!!
        val tvResult = tv.finish(phone.message)!!
        assertFalse(phoneResult.verifyPeer(tvResult.ownConfirmation))
        assertFalse(tvResult.verifyPeer(phoneResult.ownConfirmation))
        assertFalse(phoneResult.pairingKey.contentEquals(tvResult.pairingKey))
    }

    @Test fun rechazaPuntosInvalidos() {
        val tv = Spake2.tv("000000", phoneId, tvId)
        assertNull(tv.finish(ByteArray(65)))
        assertNull(tv.finish(ByteArray(64) { 4 }))
        val offCurve = P256.encode(P256.G).also { it[64] = (it[64] + 1).toByte() }
        assertNull(tv.finish(offCurve))
        assertNull(P256.decode(byteArrayOf(2) + ByteArray(32)))
    }

    @Test fun codigosValidos() {
        assertTrue(Spake2.isValidCode("000000"))
        assertFalse(Spake2.isValidCode("12345"))
        assertFalse(Spake2.isValidCode("12345a"))
        assertFalse(Spake2.isValidCode("１２３４５６"))
    }

    @Test fun vectoresDeAutenticacionYSesion() {
        val key = bytes("83e4c9d92eb26eeb6ceca43c6aa933c29affb3e83ced5d5cbc345e67b5ffab82")
        val tvNonce = ByteArray(32) { it.toByte() }
        val phoneNonce = ByteArray(32) { (it + 32).toByte() }
        assertEquals("40489b60c152acbfac8ba9cb4e7bc99d548f664b68ee4493dcaa3a19f187969d", ConnectAuth.phoneProof(key, tvId, phoneId, tvNonce, phoneNonce).hex())
        assertEquals("82518c25108ceb5e294936c090509d654e2f093736bfa20792a1b93fc293fe79", ConnectAuth.tvProof(key, tvId, phoneId, tvNonce, phoneNonce).hex())
        val keys = ConnectAuth.sessionKeys(key, tvNonce, phoneNonce)
        assertEquals("c738963470e09c81e186e527172dd21a2027eb74ac3f02188bd37a7477d06bad", keys.phoneToTv.hex())
        assertEquals("f9111161fc594e206f742be392e33044561fc96e44b1585ba3ed89b922fbd9b3", keys.tvToPhone.hex())
        val frame = keys.forPhone().seal("""{"t":"play","ref":1}""".toByteArray())
        assertEquals("0000000000000000d985bebe2cc46435ca300b04e3839857aba984f7a140a9f7bdeef4eadf3d8bfdddabcadb", frame.hex())
        assertEquals("""{"t":"play","ref":1}""", String(keys.forTv().open(frame)!!))
    }

    @Test fun elCanalRechazaRepetidosReordenadosYAlterados() {
        val keys = ConnectAuth.sessionKeys(Kdf.random(32), Kdf.random(32), Kdf.random(32))
        val phone = keys.forPhone()
        val tv = keys.forTv()
        val first = phone.seal("uno".toByteArray())
        val second = phone.seal("dos".toByteArray())
        assertNull(tv.open(second), "fuera de orden")
        assertEquals("uno", String(tv.open(first)!!))
        assertNull(tv.open(first), "repetido")
        val tampered = second.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertNull(tv.open(tampered))
        assertEquals("dos", String(tv.open(second)!!))
        // Lo que manda la TV no se puede reinyectar como si fuera del teléfono (otra clave).
        assertNull(phone.open(phone.seal("eco".toByteArray())))
        assertNull(tv.open(ByteArray(SessionCipher.OVERHEAD - 1)))
    }

    @Test fun hkdfDelRfc5869() {
        // RFC 5869, caso de prueba 1.
        val okm = Kdf.hkdf(bytes("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b"), bytes("000102030405060708090a0b0c"), bytes("f0f1f2f3f4f5f6f7f8f9"), 42)
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", okm.hex())
    }
}
