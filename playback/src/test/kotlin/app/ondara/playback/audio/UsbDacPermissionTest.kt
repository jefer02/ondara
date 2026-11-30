package app.ondara.playback.audio

import app.ondara.core.domain.UsbAccessStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class UsbDacPermissionTest {
    @Test fun `ofrece permiso para un DAC identificado sin decisión previa`() {
        assertEquals(UsbAccessStatus.CAN_REQUEST, usbPermissionStatus(available = true, granted = false, requesting = false, denied = false))
    }

    @Test fun `no pide permiso sin un DAC identificado`() {
        assertEquals(UsbAccessStatus.UNAVAILABLE, usbPermissionStatus(available = false, granted = false, requesting = false, denied = false))
    }

    @Test fun `no repite mientras el diálogo de Android esté pendiente`() {
        assertEquals(UsbAccessStatus.REQUESTING, usbPermissionStatus(available = true, granted = false, requesting = true, denied = false))
    }

    @Test fun `recuerda una negativa al volver a conectar`() {
        assertEquals(UsbAccessStatus.DENIED, usbPermissionStatus(available = true, granted = false, requesting = false, denied = true))
    }

    @Test fun `acepta el permiso del selector de Android incluso tras una negativa previa`() {
        assertEquals(UsbAccessStatus.GRANTED, usbPermissionStatus(available = true, granted = true, requesting = false, denied = true))
    }
}
