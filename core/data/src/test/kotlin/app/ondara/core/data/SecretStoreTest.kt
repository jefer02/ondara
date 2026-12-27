package app.ondara.core.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** B2: el almacén cifrado nunca confunde un fallo pasajero con «vacío» ni pisa lo guardado. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SecretStoreTest {
    @get:Rule val folder = TemporaryFolder()

    /** Keystore falso: clave AES de software y fallos a demanda. */
    private class FakeKeys : VaultKeys {
        var key: SecretKey? = null
        var failing = false
        var createdWithFile: Boolean? = null
        var file: File? = null

        override fun existing(): SecretKey? {
            check(!failing) { "Keystore ocupado" }
            return key
        }

        override fun create(): SecretKey {
            createdWithFile = file?.exists()
            return KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().also { key = it }
        }
    }

    private fun store(dir: File, keys: FakeKeys) = SecretStore(dir, keys.also { it.file = File(dir, "vault.bin") })

    @Test fun `sin archivo está vacío y al guardar crea la clave`() = runBlocking {
        val dir = folder.newFolder()
        val keys = FakeKeys()
        val first = store(dir, keys)
        assertEquals(SecretRead.Absent, first.read("a"))
        first.save("a", "uno")
        assertEquals(false, keys.createdWithFile)
        assertEquals(SecretRead.Value("uno"), store(dir, keys).read("a"))
    }

    @Test fun `un fallo pasajero no deja un mapa vacío ni sobrescribe el archivo`() = runBlocking {
        val dir = folder.newFolder()
        val keys = FakeKeys()
        store(dir, keys).save("cuentas", "secreto")
        val before = File(dir, "vault.bin").readBytes()

        keys.failing = true
        val again = store(dir, keys)
        assertTrue(again.read("cuentas") is SecretRead.Unavailable)
        assertNull(again.load("cuentas"))
        assertThrows(SecretStoreException::class.java) { runBlocking { again.save("otra", "x") } }
        assertArrayEquals(before, File(dir, "vault.bin").readBytes())

        keys.failing = false
        assertEquals("se vuelve a leer, no se quedó vacío", SecretRead.Value("secreto"), again.read("cuentas"))
        assertFalse(again.sessionsLost.value)
    }

    @Test fun `un archivo dañado se aparta como copia y pide volver a entrar`() = runBlocking {
        val dir = folder.newFolder()
        val keys = FakeKeys()
        store(dir, keys).save("cuentas", "secreto")
        val vault = File(dir, "vault.bin")
        val damaged = vault.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        vault.writeBytes(damaged)

        val again = store(dir, keys)
        assertEquals(SecretRead.Absent, again.read("cuentas"))
        assertTrue(again.sessionsLost.value)
        val copy = dir.listFiles { f -> f.name.startsWith("vault-danado-") }!!.single()
        assertArrayEquals(damaged, copy.readBytes())
        again.save("cuentas", "nuevo")
        assertEquals(SecretRead.Value("nuevo"), store(dir, keys).read("cuentas"))
    }

    @Test fun `no crea una clave nueva mientras exista el archivo de la anterior`() = runBlocking {
        val dir = folder.newFolder()
        val keys = FakeKeys()
        store(dir, keys).save("cuentas", "secreto")
        val old = File(dir, "vault.bin").readBytes()
        keys.key = null // La clave desapareció (p. ej. datos copiados a otro teléfono).

        val again = store(dir, keys)
        assertEquals(SecretRead.Absent, again.read("cuentas"))
        assertTrue(again.sessionsLost.value)
        assertArrayEquals("el archivo antiguo se conserva como copia", old, dir.listFiles { f -> f.name.startsWith("vault-danado-") }!!.single().readBytes())
        again.save("cuentas", "nuevo")
        assertEquals("la clave nueva solo se crea con el archivo antiguo ya apartado", false, keys.createdWithFile)
    }

    @Test fun `los errores al guardar se informan`() = runBlocking {
        val parent = folder.newFolder()
        val blocked = File(parent, "secrets").apply { writeText("no soy una carpeta") }
        val store = store(blocked, FakeKeys())
        assertThrows(SecretStoreException::class.java) { runBlocking { store.save("a", "b") } }
        assertEquals("lo que no se guardó tampoco queda en memoria", SecretRead.Absent, store.read("a"))
    }

    @Test fun `las cuentas no se sobrescriben si no se pudieron leer`() = runBlocking {
        val dir = folder.newFolder()
        val keys = FakeKeys()
        store(dir, keys).save("accounts", """{"youtube":[{"account":{"id":"1","name":"Ana"},"cookie":"SAPISID=x"}],"activeId":"1"}""")
        val before = File(dir, "vault.bin").readBytes()
        keys.failing = true
        // Ámbito real: la lectura pasa por Dispatchers.IO y los reintentos esperan de verdad (≈ 4 s).
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val accounts = AccountStore(store(dir, keys), scope)
            accounts.awaitLoaded()
            assertTrue(accounts.state.value.youtube.isEmpty())
            assertThrows(SecretStoreException::class.java) { runBlocking { accounts.update { it.copy(activeId = null) } } }
            assertArrayEquals(before, File(dir, "vault.bin").readBytes())

            keys.failing = false
            accounts.update { it }
            assertEquals("Ana", accounts.state.value.youtube.single().name)
        } finally {
            scope.cancel()
        }
    }
}
