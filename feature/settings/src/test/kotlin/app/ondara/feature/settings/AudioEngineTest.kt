package app.ondara.feature.settings

import app.ondara.core.domain.UsbDirectState
import app.ondara.core.domain.audio.engine.AudioEngineSettings
import app.ondara.core.domain.audio.engine.BitPerfectVerification
import app.ondara.core.domain.audio.engine.DsdMode
import app.ondara.core.domain.audio.engine.LossReason
import app.ondara.core.domain.audio.engine.OutputConfig
import app.ondara.core.domain.audio.engine.OutputKey
import app.ondara.core.domain.audio.engine.OutputKind
import app.ondara.core.domain.audio.engine.OutputMode
import app.ondara.core.domain.audio.engine.PcmFormat
import app.ondara.core.domain.audio.engine.RequestedMode
import app.ondara.core.domain.audio.engine.RouteDecision
import app.ondara.core.domain.audio.engine.SampleEncoding
import app.ondara.core.domain.audio.engine.SignalPathReport
import app.ondara.core.domain.audio.engine.SignalStage
import app.ondara.core.domain.audio.engine.StageKind
import app.ondara.core.domain.audio.engine.VolumePreference
import app.ondara.core.model.AudioOutputRoute
import app.ondara.core.model.AudioRouteKind
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AudioEngineTest {
    @Test
    fun avisosDeAjustesQueAunNoSeAplican() {
        val usb = OutputConfig.defaultFor(OutputKind.USB_DAC)
        assertNull(volumeNote(OutputKind.USB_DAC, VolumePreference.HARDWARE))
        assertEquals(PendingNotes.USB_VOLUME, volumeNote(OutputKind.USB_DAC, VolumePreference.SOFTWARE_HQ))
        assertEquals(PendingNotes.SYSTEM_VOLUME, volumeNote(OutputKind.SPEAKER, VolumePreference.HARDWARE))
        assertEquals(PendingNotes.USB_MODE, modeNote(OutputKind.USB_DAC, RequestedMode.PROCESSED_HQ))
        assertNull(modeNote(OutputKind.SPEAKER, RequestedMode.PROCESSED_HQ))
        val boosted = usb.copy(preamp = usb.preamp.copy(gainDb = 6.0))
        assertNull(preampNote(OutputKind.USB_DAC, usb, hardwareVolume = true))
        assertEquals(PendingNotes.USB_PREAMP_HW, preampNote(OutputKind.USB_DAC, boosted, hardwareVolume = true))
        assertEquals(PendingNotes.USB_PREAMP_DIGITAL, preampNote(OutputKind.USB_DAC, boosted, hardwareVolume = false))
        assertTrue(preampNote(OutputKind.SPEAKER, boosted, hardwareVolume = false)!!.contains("bit-perfect"))
    }

    @Test
    fun modosPorSalida() {
        val hqAndSystem = listOf(RequestedMode.PROCESSED_HQ, RequestedMode.SYSTEM)
        val direct = listOf(RequestedMode.DIRECT_AUTO) + hqAndSystem
        assertEquals(hqAndSystem, modeOptions(OutputKind.BLUETOOTH).map { it.value })
        assertEquals(direct, modeOptions(OutputKind.SPEAKER).map { it.value })
        assertEquals(direct, modeOptions(OutputKind.WIRED).map { it.value })
        assertEquals(listOf(RequestedMode.BIT_PERFECT) + direct, modeOptions(OutputKind.USB_DAC).map { it.value })
    }

    @Test
    fun opcionesDeshabilitadas() {
        val hardware = VolumePreference.HARDWARE
        assertTrue(volumeOptions(false).single { it.value == hardware }.unavailable.orEmpty().contains("Feature Unit"))
        assertNull(volumeOptions(true).single { it.value == hardware }.unavailable)
        assertEquals("DSD nativo aún no disponible; se usa DoP", dsdOptions.single { it.value == DsdMode.NATIVE }.unavailable)
    }

    @Test
    fun cabeceraYMd5ReflejanLaRutaYLaVerificacion() {
        val loss = SignalStage(StageKind.RESAMPLER, "SRC", altersSamples = true)
        val paths = listOf(
            null,
            SignalPathReport(emptyList(), OutputMode.BIT_PERFECT),
            SignalPathReport(listOf(loss), OutputMode.PROCESSED),
        )
        val decision = RouteDecision(OutputMode.PROCESSED, PcmFormat(96_000, 2, SampleEncoding.INT16), loss = LossReason.FIXED_RATE)
        for (path in paths) for (verification in BitPerfectVerification.entries) for (md5 in BitPerfectVerification.entries) {
            val state = signalPathUi(path, decision, UsbDirectState(
                verification = verification, flacMd5 = md5, sampleRateHz = 48_000, verifiedFrames = 2_880_000,
            ))
            val verified = path?.isBitPerfect == true && verification == BitPerfectVerification.VERIFIED
            val expected = when {
                path == null -> "Sin reproducción"
                verification == BitPerfectVerification.MISMATCH -> "No bit-perfect: las muestras enviadas y decodificadas no coinciden"
                verified -> "Bit-perfect verificado"
                path.isBitPerfect -> "Bit-perfect (sin verificar todavía)"
                else -> "No bit-perfect: ${LossReason.FIXED_RATE.text}"
            }
            assertEquals(expected, state.headline)
            assertEquals(if (verified) "1,00 min verificados" else null, state.verificationDuration)
            assertEquals(path != null && md5 == BitPerfectVerification.VERIFIED, state.decoderCheck != null)
            if (path?.mode == OutputMode.PROCESSED) assertEquals(LossReason.FIXED_RATE.text, state.stages.single().loss)
        }
    }

    @Test
    fun verificacionUsbAnteriorNoSeAplicaAUnaSalidaInterna() {
        val bluetooth = AudioOutputRoute(1, AudioRouteKind.BLUETOOTH, "Auriculares")
        val usb = UsbDirectState(claimed = true, verification = BitPerfectVerification.VERIFIED,
            flacMd5 = BitPerfectVerification.VERIFIED)
        val signal = signalPathUi(SignalPathReport(emptyList(), OutputMode.PROCESSED), null, usb.onRoute(bluetooth))
        assertTrue(signal.headline.startsWith("No bit-perfect"))
        assertNull(signal.decoderCheck)
        assertTrue(signal.diagnostics.isEmpty())
    }

    @Test
    fun dacActivoPrimeroYEdicionPorClave() {
        val connectedKey = OutputKey.usb(1, 2, "A")
        val otherKey = OutputKey.usb(1, 2, "B")
        val dac = AudioOutputRoute(1, AudioRouteKind.USB_DAC, "DAC", sampleRatesHz = listOf(96_000))
        val outputs = engineOutputs(dac, dac, connectedKey, true, setOf(otherKey))
        assertEquals(connectedKey, outputs.first().key)
        assertTrue(outputs.first().hardwareVolume)
        assertFalse(outputs.single { it.key == otherKey }.hardwareVolume)
        assertFalse(engineOutputs(dac, dac, null, false, emptySet()).first().editable)

        val store = object : AudioEngineSettings {
            override val configs = MutableStateFlow(emptyMap<OutputKey, OutputConfig>())
            override val dacVolumes = MutableStateFlow(emptyMap<OutputKey, Double>())
            override fun update(key: OutputKey, transform: (OutputConfig) -> OutputConfig) {
                configs.value = configs.value + (key to transform(configFor(key)))
            }
            override fun rememberDacVolume(key: OutputKey, db: Double) = Unit
        }
        applyEngineEdit(store, AudioEngineEvent.Update(otherKey) { it.copy(fixedSampleRateHz = 96_000) })
        assertEquals(96_000, store.configFor(otherKey).fixedSampleRateHz)
        assertNull(store.configFor(connectedKey).fixedSampleRateHz)
        applyEngineEdit(store, AudioEngineEvent.Reset(otherKey))
        assertEquals(OutputConfig.defaultFor(OutputKind.USB_DAC), store.configFor(otherKey))
        assertNotNull(store.configs.value[otherKey])
    }
}
