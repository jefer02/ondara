package app.ondara.core.dsp

import app.ondara.core.domain.audio.engine.DitherMode
import app.ondara.core.domain.audio.engine.SampleEncoding
import app.ondara.core.domain.audio.engine.SrcQuality
import org.junit.Assert.assertEquals
import org.junit.Test

class DspChainConfigTest {
    @Test fun codigosDelMotor() {
        assertEquals(listOf(0, 1, 2, 3, 4, -1, -1), SampleEncoding.entries.map { it.nativeCode })
        assertEquals(listOf(0, 1, 2, 3), DitherMode.entries.map { it.nativeCode })
        assertEquals(listOf(0, 1), SrcQuality.entries.map { it.nativeCode })
    }
}
