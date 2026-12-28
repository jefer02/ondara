package app.ondara.core.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

/** Inicio y Novedades se guardan por cuenta: iniciar sesión no debe servir el Inicio anónimo (ni el de otra cuenta). */
class AccountCacheKeyTest {
    @Test fun `sin cuenta la clave es la de siempre`() {
        assertEquals("home", accountCacheKey("home", null))
        assertEquals("home", accountCacheKey("home", ""))
    }

    @Test fun `cada cuenta tiene su clave y es estable`() {
        val ana = accountCacheKey("home", "@ana")
        assertNotEquals("home", ana)
        assertNotEquals(ana, accountCacheKey("home", "@beto"))
        assertEquals(ana, accountCacheKey("home", "@ana"))
        assertNotEquals(ana, accountCacheKey("news", "@ana"))
    }

    @Test fun `el id de la cuenta no queda en claro en la base de datos`() {
        assertFalse("ana" in accountCacheKey("home", "@ana"))
    }
}
