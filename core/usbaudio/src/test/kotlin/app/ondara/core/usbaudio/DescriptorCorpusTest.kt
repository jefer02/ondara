package app.ondara.core.usbaudio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DescriptorCorpusTest {
    private fun descriptor(name: String): ByteArray =
        checkNotNull(javaClass.getResource("/descriptors/$name.hex")).readText().lineSequence()
            .map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }
            .flatMap { it.split(' ').asSequence() }.map { it.toInt(16).toByte() }.toList().toByteArray()

    @Test fun `perfiles UAC2 enlazan terminales relojes y permisos por canal`() {
        for ((name, width) in listOf("uac2-empaquetado" to 3, "uac2-volumen" to 4, "uac2-selector" to 2)) {
            val alt = UacDescriptors.parse(descriptor(name), 1).alts.single()
            assertTrue(alt.pcm && alt.sampleRates.isEmpty())
            assertEquals(2, alt.channels)
            assertEquals(width, alt.subslotBytes)
            assertEquals(if (width == 2) 16 else 24, alt.bitResolution)
            assertEquals(SyncType.ASYNC, alt.endpoint.sync)
            assertEquals(1, alt.endpoint.address)
            assertEquals(0x81, alt.feedback?.address)
            val control = checkNotNull(alt.control)
            assertEquals(2, control.outputTerminalId)
            assertEquals(7, control.clockSources[40])
            if (width == 2) {
                assertEquals(42, control.terminalClockId)
                assertEquals(listOf(40, 41), control.clockSelectors[42])
            } else assertEquals(40, control.terminalClockId)
            if (width == 4) {
                val feature = checkNotNull(control.feature)
                assertEquals(ControlAccess.READ, feature.volume(0))
                assertEquals(ControlAccess.READ_WRITE, feature.mute(0))
                assertEquals(ControlAccess.NONE, feature.volume(1))
            } else assertNull(control.feature)
        }
    }

    @Test fun `UAC1 declara frecuencia y control maestro`() {
        val raw = descriptor("uac1-adaptativo")
        assertEquals(1, UacDescriptors.selectConfiguration(raw))
        val alt = UacDescriptors.parse(raw, 1).alts.single()
        assertEquals(SyncType.ADAPTIVE, alt.endpoint.sync)
        assertEquals(listOf(44100, 48000), alt.sampleRates)
        assertTrue(alt.samplingFrequencyControl)
        assertEquals(ControlAccess.READ_WRITE, alt.control?.feature?.volume(0))
        assertEquals(ControlAccess.NONE, alt.control?.feature?.mute(1))
    }

    @Test fun `UAC3 se reconoce y solo transmite por la configuración compatible`() {
        val raw = descriptor("uac3-compatible")
        val first = raw.copyOf(raw.u16(2))
        assertNull(UacDescriptors.selectConfiguration(first))
        assertEquals(UacVersion.UAC3, UacDescriptors.parse(first).version)
        assertTrue(UacDescriptors.parse(first).alts.isEmpty())
        assertEquals(2, UacDescriptors.selectConfiguration(raw))
        assertEquals(2, UacDescriptors.selectConfiguration(descriptor("uac1-adaptativo") + raw))
        assertEquals(UacVersion.UAC2, UacDescriptors.parse(raw, 2).alts.single().version)
    }

    @Test fun `una ruta circular y una longitud truncada no inventan terminales`() {
        val control = checkNotNull(UacDescriptors.parse(descriptor("malformado")).alts.single().control)
        assertNull(control.outputTerminalId)
        assertNull(control.feature)
    }

    @Test fun `excepciones del recurso y del JSON editable se indexan por VID y PID`() {
        assertEquals(20L, UsbQuirks.bundled[0x0644, 0x804a]?.rateChangeDelayMs)
        val raw = """[{"vid":"0xabcd","pid":"00FF","name":"Prueba","feedbackBytes":3,"ignoreRates":[96000],
            "ignoreVolume":true,"forceAltSetting":2,"maxBufferMs":60,"note":"Perfil sintético de prueba"}]"""
        val quirk = checkNotNull(UsbQuirks.parse(raw)[0xabcd, 255])
        assertEquals(3, quirk.feedbackBytes)
        assertEquals(setOf(96000), quirk.ignoreRates)
        assertTrue(quirk.ignoreVolume)
        assertEquals(2, quirk.forceAltSetting)
        assertEquals(60, quirk.maxBufferMs)
    }
}
