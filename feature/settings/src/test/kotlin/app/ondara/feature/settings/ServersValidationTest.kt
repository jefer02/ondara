package app.ondara.feature.settings

import app.ondara.core.model.ServerConfig
import app.ondara.core.model.ServerKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ServersValidationTest {
    private val base = ServerConfig("", ServerKind.SUBSONIC, "Casa", "https://nd.local", "ana")

    @Test fun `servidor nuevo completo`() = assertNull(ServersViewModel.validate(base, "pw"))

    @Test fun `servidor nuevo sin contraseña`() = assertEquals("Falta la contraseña", ServersViewModel.validate(base, null))

    @Test fun `editar sin cambiar la contraseña`() = assertNull(ServersViewModel.validate(base.copy(id = "x"), null))

    @Test fun `sin usuario`() = assertEquals("Falta el usuario", ServersViewModel.validate(base.copy(username = ""), "pw"))

    @Test fun `extensión sin usuario ni token`() = assertNull(ServersViewModel.validate(base.copy(kind = ServerKind.ADDON, username = ""), null))

    @Test fun `la opción Lossless existe y va primero`() = assertEquals("Lossless", SettingsViewModel.QUALITIES.first().label)

    @Test fun `avisa al guardar un servidor http nuevo o al cambiar a http`() {
        assertTrue(ServersViewModel.needsCleartextWarning("http://192.168.1.5:4533", null))
        assertTrue(ServersViewModel.needsCleartextWarning(" HTTP://nas.local ", "https://nas.local"))
        assertTrue(ServersViewModel.needsCleartextWarning("http://otro.local", "http://nas.local"))
    }

    @Test fun `no avisa con https ni al editar un http ya aceptado`() {
        assertFalse(ServersViewModel.needsCleartextWarning("https://nas.local", null))
        assertFalse(ServersViewModel.needsCleartextWarning("nas.local", null))
        assertFalse(ServersViewModel.needsCleartextWarning("http://nas.local/", "http://NAS.local"))
    }
}
