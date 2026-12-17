package app.ondara.core.domain.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class OverlapPolicyTest {
    @Test fun preservaLaRutaLimpiaYLaRepeticionIndividual() {
        assertFalse(OverlapPolicy.allows(true, false, false, 1f, 1f))
        assertFalse(OverlapPolicy.allows(false, true, false, 1f, 1f))
        assertFalse(OverlapPolicy.allows(false, false, true, 1f, 1f))
        assertFalse(OverlapPolicy.allows(false, false, false, 1.1f, 1f))
    }

    @Test fun limitaElFundidoPorLaDuracionYElPcmYaDisponible() {
        assertEquals(5_000_000L, OverlapPolicy.durationUs(5, 20_000_000, 8_000_000))
        assertEquals(2_000_000L, OverlapPolicy.durationUs(5, 4_000_000, 8_000_000))
        assertEquals(900_000L, OverlapPolicy.durationUs(5, 20_000_000, 1_000_000))
        assertNull(OverlapPolicy.durationUs(5, 20_000_000, 550_000))
        assertNull(OverlapPolicy.durationUs(0, 20_000_000, 8_000_000))
    }
}
