package app.ondara.feature.connect

import app.ondara.connect.FoundTv
import app.ondara.connect.PhoneConnectState
import app.ondara.connect.TvDevice
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Filas del selector de dispositivos (decisión 176). */
class ConnectRowsTest {
    private fun found(id: Char, name: String, host: String) = FoundTv(id.toString().repeat(32), name, host, 8765, version = 2)

    @Test fun dosTelevisoresConElMismoNombreSeDistinguenPorSuDireccion() {
        val rows = ConnectViewModel.rowsOf(
            listOf(found('a', "TV Samsung", "192.168.1.23"), found('b', "TV Samsung", "192.168.1.140"), found('c', "TV del salón", "192.168.1.9")),
            emptyList(),
            PhoneConnectState.Idle,
        )
        assertEquals(listOf("IP …23", "IP …140", null), rows.map { it.detail })
        assertEquals("IP …ab12", ConnectViewModel.hostSuffix("fe80::1:ab12"))
    }

    @Test fun elConectadoSaleSiempreYAunqueNoSeVeaEnLaRed() {
        val tv = TvDevice("d".repeat(32), "TV del dormitorio", "192.168.1.30", 8765, paired = true)
        val rows = ConnectViewModel.rowsOf(listOf(found('a', "TV Samsung", "192.168.1.23")), emptyList(), PhoneConnectState.Connected(tv))
        assertTrue(rows.first().connected)
        assertEquals(tv.id, rows.first().device.id)
        val reconnecting = ConnectViewModel.rowsOf(emptyList(), emptyList(), PhoneConnectState.Connecting(tv, reconnecting = true))
        assertTrue(reconnecting.single().connected)
        val connecting = ConnectViewModel.rowsOf(listOf(found('d', "TV del dormitorio", "192.168.1.30")), emptyList(), PhoneConnectState.Connecting(tv))
        assertTrue(connecting.single().connecting)
        assertNull(connecting.single().detail)
    }
}
