package app.ondara.feature.settings

import app.ondara.core.model.ServerConfig
import app.ondara.core.model.ServerKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ServersValidationTest {
    private val base = ServerConfig("", ServerKind.SUBSONIC, "Casa", "https://nd.local", "ana")

    @Test fun `servidor nuevo completo`() = assertNull(ServersViewModel.validate(base, "pw"))

    @Test fun `servidor nuevo sin contraseña`() = assertEquals("Falta la contraseña", ServersViewModel.validate(base, null))

    @Test fun `editar sin cambiar la contraseña`() = assertNull(ServersViewModel.validate(base.copy(id = "x"), null))

    @Test fun `sin usuario`() = assertEquals("Falta el usuario", ServersViewModel.validate(base.copy(username = ""), "pw"))

    @Test fun `extensión sin usuario ni token`() = assertNull(ServersViewModel.validate(base.copy(kind = ServerKind.ADDON, username = ""), null))

    @Test fun `la opción Lossless existe y va primero`() = assertEquals("Lossless", SettingsViewModel.QUALITIES.first().label)
}
