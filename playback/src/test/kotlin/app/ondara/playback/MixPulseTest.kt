package app.ondara.playback

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class MixPulseTest {
    @Test
    fun `solo ajusta el cruce cuando hay un pulso reciente y repetido`() {
        val pulse = MixPulse()
        assertNull(pulse.nearestCue(5130, 0))
        for (ms in 0L..2500L step 25) {
            pulse.sample(ms, if (ms % 500 == 0L) .5f else .04f)
        }
        assertEquals(5000L, pulse.nearestCue(5130, 2500))
        assertNull(pulse.nearestCue(5130, 4000))
    }
}
