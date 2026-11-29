package app.ondara.playback.audio

import app.ondara.core.model.AudioRouteKind
import app.ondara.core.model.BitPerfectState
import app.ondara.playback.audio.UsbAudioLogic.MixerOption
import app.ondara.playback.audio.UsbAudioLogic.PcmFormat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class UsbAudioLogicTest {
    private val stereo = 12 // AudioFormat.CHANNEL_OUT_STEREO
    private val pcm24at96 = PcmFormat(UsbAudioLogic.ENCODING_PCM_24BIT_PACKED, 96_000, stereo)
    private val pcm16at44 = PcmFormat(UsbAudioLogic.ENCODING_PCM_16BIT, 44_100, stereo)

    @Test fun `un DAC USB se mapea con sus capacidades ordenadas`() {
        val route = UsbAudioLogic.routeOf(
            7, UsbAudioLogic.TYPE_USB_HEADSET, "FiiO KA3", intArrayOf(96_000, 44_100, 0, 44_100), intArrayOf(22, 2, 4, 21, 99),
            intArrayOf(2, 0), phoneModel = "Pixel 8", manufacturer = "FiiO", supportsBitPerfect = true,
        )!!
        assertEquals(AudioRouteKind.USB_DAC, route.kind)
        assertEquals("FiiO KA3", route.name)
        assertEquals(listOf(44_100, 96_000), route.sampleRatesHz)
        assertEquals(listOf(16, 24, 32, -32), route.bitDepths)
        assertEquals(listOf(2), route.channelCounts)
        assertEquals(32, route.maxBitDepth)
        assertEquals("FiiO", route.manufacturer)
    }

    @Test fun `el nombre del teléfono no se usa como nombre de salida y los tipos ajenos se ignoran`() {
        val speaker = UsbAudioLogic.routeOf(1, UsbAudioLogic.TYPE_BUILTIN_SPEAKER, "Pixel 8", IntArray(0), IntArray(0), IntArray(0), "Pixel 8")
        assertEquals("Altavoz", speaker?.name)
        val builtinMic = 15
        assertNull(UsbAudioLogic.routeOf(2, builtinMic, "Mic", IntArray(0), IntArray(0), IntArray(0), "Pixel 8"))
    }

    @Test fun `prioridad Bluetooth, USB, cable y altavoz`() {
        fun r(type: Int) = UsbAudioLogic.routeOf(type, type, null, IntArray(0), IntArray(0), IntArray(0), "")!!
        val speaker = r(UsbAudioLogic.TYPE_BUILTIN_SPEAKER)
        val usb = r(UsbAudioLogic.TYPE_USB_DEVICE)
        val bt = r(UsbAudioLogic.TYPE_BLUETOOTH_A2DP)
        assertEquals(usb, UsbAudioLogic.activeRoute(listOf(speaker, usb)))
        assertEquals(bt, UsbAudioLogic.activeRoute(listOf(speaker, usb, bt)))
        assertNull(UsbAudioLogic.activeRoute(emptyList()))
    }

    @Test fun `solo se elige un mezclador bit a bit con el formato exacto`() {
        val options = listOf(
            MixerOption(pcm24at96, bitPerfect = false),
            MixerOption(pcm24at96.copy(sampleRateHz = 48_000), bitPerfect = true),
            MixerOption(pcm16at44, bitPerfect = true),
        )
        assertNull(UsbAudioLogic.pickBitPerfectMixer(options, pcm24at96))
        assertEquals(MixerOption(pcm16at44, true), UsbAudioLogic.pickBitPerfectMixer(options, pcm16at44))
        assertNull(UsbAudioLogic.pickBitPerfectMixer(emptyList(), pcm16at44), "sin soporte en el dispositivo")
    }

    @Test fun `máquina de estados de bit-perfect`() {
        val ok = MixerOption(pcm24at96, true)
        // Conectar y confirmar.
        assertEquals(BitPerfectState.BIT_PERFECT, UsbAudioLogic.bitPerfectState(true, true, true, pcm24at96, ok))
        // Cambio de pista 96 → 44,1 kHz antes de reconfigurar: el mezclador sigue a 96 kHz.
        assertEquals(BitPerfectState.RESAMPLED, UsbAudioLogic.bitPerfectState(true, true, true, pcm16at44.copy(encoding = 21), ok))
        // Misma frecuencia pero otra codificación: no se puede afirmar nada.
        assertEquals(BitPerfectState.UNVERIFIABLE, UsbAudioLogic.bitPerfectState(true, true, true, pcm24at96.copy(encoding = 4), ok))
        // Desconexión, interruptor apagado, Android < 14, sin confirmación, sin soporte.
        assertEquals(BitPerfectState.UNVERIFIABLE, UsbAudioLogic.bitPerfectState(true, false, true, pcm24at96, ok))
        assertEquals(BitPerfectState.UNVERIFIABLE, UsbAudioLogic.bitPerfectState(true, true, false, pcm24at96, ok))
        assertEquals(BitPerfectState.UNVERIFIABLE, UsbAudioLogic.bitPerfectState(false, true, true, pcm24at96, ok))
        assertEquals(BitPerfectState.UNVERIFIABLE, UsbAudioLogic.bitPerfectState(true, true, true, pcm24at96, null))
        // Un mezclador por defecto (no bit a bit) a la misma frecuencia tampoco es bit-perfect.
        assertEquals(BitPerfectState.UNVERIFIABLE, UsbAudioLogic.bitPerfectState(true, true, true, pcm24at96, MixerOption(pcm24at96, false)))
    }
}
