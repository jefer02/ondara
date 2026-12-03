package app.ondara.playback.audio

import app.ondara.core.domain.audio.engine.VolumeControl

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioSink
import app.ondara.core.domain.UsbDirectState
import app.ondara.core.domain.audio.engine.BitPerfectVerification
import app.ondara.core.usbaudio.IsoStream
import app.ondara.core.usbaudio.IsoStreamConfig
import app.ondara.core.usbaudio.IsoStreamFactory
import app.ondara.core.usbaudio.IsoStreamStats
import app.ondara.core.usbaudio.UacDescriptors
import app.ondara.playback.DeviceAudioSink
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UsbDirectTest {
    @Test
    fun `la ampliación conserva las muestras con signo y el 24 en 32 recupera el mismo PCM`() {
        val pcm16 = bytes(0xFF, 0x7F, 0x00, 0x80, 0xFF, 0xFF)
        val pcm24 = bytes(0, 0xFF, 0x7F, 0, 0x00, 0x80, 0, 0xFF, 0xFF)
        val pcm32 = bytes(0, 0, 0xFF, 0x7F, 0, 0, 0x00, 0x80, 0, 0, 0xFF, 0xFF)
        assertArrayEquals(pcm24, convert(pcm16, UsbPcm.INT16, 3, 24))
        assertArrayEquals(pcm32, convert(pcm16, UsbPcm.INT16, 4, 32))
        assertArrayEquals(pcm32, convert(pcm24, UsbPcm.INT24, 4, 24))
        assertArrayEquals(pcm24, convert(pcm32, UsbPcm.INT32, 3, 24))
    }

    @Test
    fun `float de un FLAC de 24 bits llega exacto al DAC sin dither`() {
        // Muestras de 24 bits (−2^23, 1, 2^23 − 1) tal como las entrega el decodificador en float.
        val ints = intArrayOf(-(1 shl 23), 1, (1 shl 23) - 1)
        val floats = ByteBuffer.allocate(ints.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        ints.forEach { floats.putFloat(it / (1 shl 23).toFloat()) }
        val out = ByteBuffer.allocate(ints.size * 3)
        val exact = repackUsbPcm(ByteBuffer.wrap(floats.array()).order(ByteOrder.LITTLE_ENDIAN), out, UsbPcm.FLOAT, ints.size, 3, 24)
        assertTrue(exact)
        assertArrayEquals(bytes(0, 0, 0x80, 1, 0, 0, 0xFF, 0xFF, 0x7F), out.array())
        // Un valor con más precisión que 24 bits ya no es exacto (se aplica dither).
        val fine = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(0.3f).array()
        assertFalse(repackUsbPcm(ByteBuffer.wrap(fine).order(ByteOrder.LITTLE_ENDIAN), ByteBuffer.allocate(3), UsbPcm.FLOAT, 1, 3, 24))
    }

    @Test
    fun `float fuera de rango satura a 24 o 32 bits`() {
        val pcm = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putFloat(-2f).putFloat(2f).array()
        assertArrayEquals(bytes(0, 0, 0x80, 0xFF, 0xFF, 0x7F), convert(pcm, UsbPcm.FLOAT, 3, 24))
        assertArrayEquals(bytes(0, 0, 0, 0x80, 0xFF, 0xFF, 0xFF, 0x7F), convert(pcm, UsbPcm.FLOAT, 4, 32))
    }

    @Test
    fun `el parser toma los perfiles de la configuración activa`() {
        val raw = configuration(1, UAC1) + configuration(2, UAC2)
        assertEquals(1, UacDescriptors.parse(raw, 1).alts.size)
        assertEquals(2, UacDescriptors.parse(raw, 2).alts.size)
        assertTrue(UacDescriptors.parse(raw, 3).alts.isEmpty())
    }

    @Test
    fun `UAC1 filtra frecuencia y canales y construye una configuración full speed`() {
        val alt = UacDescriptors.parse(UAC1).run {
            assertTrue(directAlts(96_000, 2, 16).isEmpty())
            assertTrue(directAlts(48_000, 1, 16).isEmpty())
            assertTrue(directAlts(48_000, 2, 24).isEmpty())
            directAlts(48_000, 2, 16).single()
        }
        assertEquals(IsoStreamConfig(7, 1, 192, false, 1, 48_000, 4), alt.streamConfig(7, 48_000, false))
        val requests = recordingTransfer { request, data ->
            if (request.type == 0x22) assertArrayEquals(bytes(0x80, 0xBB, 0), data)
            if (request.type == 0xA2) bytes(0x80, 0xbb, 0).copyInto(data)
            data.size
        }
        assertEquals(RateResult(true), requests.setRate(alt, 48_000))
        assertEquals(listOf(UacRequest(0x22, 1, 0x0100, 1), UacRequest(0xA2, 0x81, 0x0100, 1)), requests.calls)
    }

    @Test
    fun `UAC1 distingue lectura ausente de respuesta incorrecta`() {
        val alt = UacDescriptors.parse(UAC1).alts.single()
        for (received in listOf(-1, 2, 3)) {
            val transfer = UsbControlTransfer { request, data -> if (request.type == 0x22) data.size else received }
            assertEquals(if (received < 0) RateResult(false) else null, transfer.setRate(alt, 48000))
        }
    }

    @Test
    fun `UAC2 conmuta y verifica el selector cuando RANGE excluye la frecuencia`() {
        val original = UacDescriptors.parse(UAC2).alts.first()
        val control = checkNotNull(original.control)
        val alt = original.copy(control = control.copy(terminalClockId = 42, clockSelectors = mapOf(42 to listOf(39, 41))))
        for (canSwitch in listOf(true, false)) {
            var active = 1
            val usb = recordingTransfer { request, data ->
                val entity = request.index ushr 8
                val rate = if (entity == 39) 48000 else 96000
                val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
                when {
                    entity == 42 && request.type == 0x21 -> {
                        if (canSwitch) active = data[0].toInt()
                        1
                    }
                    entity == 42 -> buffer.put(active.toByte()).position()
                    request.request == 2 -> buffer.putShort(1).putInt(rate).putInt(rate).putInt(0).position()
                    else -> buffer.putInt(rate).position()
                }
            }
            assertEquals(if (canSwitch) RateResult(true) else null, usb.setRate(alt, 96000))
            val set = UacRequest(0x21, 1, 0x100, 0x2a02)
            val index = usb.calls.indexOf(set)
            assertTrue(index >= 0)
            assertEquals(set.copy(type = 0xa1), usb.calls[index + 1])
        }
    }

    @Test
    fun `UAC2 elige el perfil más pequeño y cuenta las transacciones de high speed`() {
        val descriptors = UacDescriptors.parse(UAC2)
        val alt = descriptors.directAlts(96_000, 2, 24).first()
        assertEquals(1, alt.altSetting)
        assertEquals(2, descriptors.directAlts(96_000, 2, 32).single().altSetting)
        assertNull(alt.streamConfig(7, 96_000, false))
        assertEquals(IsoStreamConfig(7, 1, 1024, true, 1, 96_000, 6, 0x81, 4), alt.streamConfig(7, 96_000, true))
    }

    @Test
    fun `UAC2 usa el reloj del terminal y comprueba el valor devuelto`() {
        val alt = UacDescriptors.parse(UAC2).alts.first()
        var rate = 48_000
        var locked = false
        val requests = recordingTransfer { request, data ->
            val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            when (request.type to request.request) {
                0xA1 to 2 -> {
                    buffer.putShort(1)
                    buffer.putInt(48_000).putInt(96_000).putInt(48_000)
                    buffer.position()
                }
                0xA1 to 1 -> { buffer.putInt(rate); Int.SIZE_BYTES }
                0x21 to 1 -> {
                    if (!locked) rate = buffer.int
                    Int.SIZE_BYTES
                }
                else -> -1
            }
        }
        assertEquals(RateResult(true), requests.setRate(alt, 96_000))
        val get = UacRequest(0xA1, 1, 0x0100, 0x2902)
        assertEquals(listOf(get, get.copy(request = 2), get.copy(type = 0x21), get), requests.calls)
        requests.calls.clear()
        assertNull(requests.setRate(alt, 44_100))
        assertEquals(listOf(get, get.copy(request = 2)), requests.calls)
        requests.calls.clear()
        locked = true
        assertNull(requests.setRate(alt, 48_000))
        assertEquals(listOf(get, get.copy(request = 2), get.copy(type = 0x21), get), requests.calls)
    }

    @Test
    fun `Feature Unit UAC1 consulta el rango y escribe volumen y mute en el canal maestro`() {
        val alt = UacDescriptors.parse(UAC1).alts.single()
        val usb = recordingTransfer { request, data ->
            val value = when (request.request) {
                0x82 -> -4096
                0x83 -> 0
                0x84 -> 256
                else -> -2048
            }
            if (request.type == 0xA1) {
                ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).putShort(value.toShort())
            }
            data.size
        }
        val controls = checkNotNull(UsbFeatureControls.open(usb, alt))
        assertEquals(VolumeControl.Hardware(-16.0, 0.0, 1.0, hasMute = true), controls.hardware)
        assertEquals(-8.0, controls.volumeDb())
        // −8,4 dB se cuantiza al paso de 1 dB del DAC: −8 dB = −2048 unidades, y devuelve lo releído.
        assertEquals(-8.0, controls.setVolumeDb(-8.4))
        assertTrue(controls.setMute(true))
        val volume = UacRequest(0xA1, 0x82, 0x0200, 0x0300)
        assertEquals(
            listOf(volume, volume.copy(request = 0x83), volume.copy(request = 0x84), volume.copy(request = 0x81),
                volume.copy(type = 0x21, request = 1), volume.copy(request = 0x81), UacRequest(0x21, 1, 0x0100, 0x0300)),
            usb.calls,
        )
    }

    @Test
    fun `Feature Unit UAC2 usa RANGE y CUR para volumen y mute`() {
        val alt = UacDescriptors.parse(UAC2).alts.first()
        val usb = recordingTransfer { request, data ->
            val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            when (request) {
                UacRequest(0xA1, 2, 0x0200, 0x0702) -> buffer.putShort(1).putShort(-4096).putShort(0).putShort(256).position()
                UacRequest(0xA1, 1, 0x0200, 0x0702) -> buffer.putShort(-2048).position()
                else -> data.size
            }
        }
        val controls = checkNotNull(UsbFeatureControls.open(usb, alt))
        assertEquals(-16.0, controls.hardware?.minDb)
        assertEquals(-8.0, controls.volumeDb())
        assertEquals(-8.0, controls.setVolumeDb(-8.0))
        assertTrue(controls.setMute(true))
        assertEquals(
            listOf(
                UacRequest(0xA1, 2, 0x0200, 0x0702),
                UacRequest(0xA1, 1, 0x0200, 0x0702),
                UacRequest(0x21, 1, 0x0200, 0x0702),
                UacRequest(0xA1, 1, 0x0200, 0x0702),
                UacRequest(0x21, 1, 0x0100, 0x0702),
            ),
            usb.calls,
        )
    }

    @Test
    fun `el estado espera PCM en el bus y distingue entero de float`() {
        for (encoding in listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT)) {
            val native = FakeStream()
            var state = UsbDirectState()
            val sink = directSink({ native }, { state = it })
            sink.play()
            assertTrue(sink.start(config(encoding), if (encoding == C.ENCODING_PCM_FLOAT) null else 16))
            val sample = ByteBuffer.wrap(ByteArray(if (encoding == C.ENCODING_PCM_FLOAT) 8 else 4))
            assertTrue(sink.handleBuffer(sample, 1000L, 1))
            assertNull(state.formatLabel)
            native.played = 1
            assertEquals(1020L, sink.getCurrentPositionUs(false))
            assertEquals("Controlador propio: directo al DAC · 48 kHz / 24 bits", state.formatLabel)
            assertEquals(encoding != C.ENCODING_PCM_FLOAT, state.bitPerfect)
            sink.pause()
            assertNull(state.formatLabel)
            // Un seek ya no suelta el DAC; sí cuando la pista pasa a Android o el reproductor se reinicia.
            sink.flush()
            assertFalse(native.closed)
            sink.releaseDevice()
            assertTrue(native.closed)
            assertFalse(state.claimed)
        }
    }

    @Test
    fun `el fallo de arranque usa Android con el buffer intacto`() {
        var state = UsbDirectState()
        val android = RecordingSink()
        val native = FakeStream(started = false)
        val sink = DeviceAudioSink(android.sink, android.sink, directSink({ native }, { state = it }), { true }) { false }
        sink.configure(config())
        assertTrue(sink.handleBuffer(ByteBuffer.wrap(ByteArray(8)), 1000L, 1))
        assertEquals(0 to 1000L, android.buffer)
        assertTrue(native.closed)
        assertFalse(state.claimed)
        assertTrue(state.failure.orEmpty().contains("iniciar"))
    }

    @Test
    fun `un fallo con escritura parcial pasa a Android solo el resto del buffer`() {
        val native = FakeStream(writeLimit = 6)
        var state = UsbDirectState()
        val android = RecordingSink()
        val sink = DeviceAudioSink(android.sink, android.sink, directSink({ native }, { state = it }), { true }) { false }
        sink.decodedSourceBits = 16
        sink.configure(config())
        sink.play()
        val pcm = ByteBuffer.wrap(ByteArray(8))
        assertFalse(sink.handleBuffer(pcm, 1000L, 1))
        assertEquals(4, pcm.position())
        native.failed = true
        assertTrue(sink.handleBuffer(pcm, 1000L, 1))
        assertEquals(4 to 1020L, android.buffer)
        assertTrue(native.closed)
        assertTrue(state.failure.orEmpty().contains("conexión"))
    }

    @Test
    fun `un anillo lleno conserva la posición de entrada y reintenta la misma conversión`() {
        val native = FakeStream(writeLimit = 0)
        val sink = directSink({ native }) {}
        sink.play()
        assertTrue(sink.start(config(), 16))
        val pcm = ByteBuffer.wrap(bytes(0xFF, 0x7F, 0, 0x80))
        assertFalse(sink.handleBuffer(pcm, 1000L, 1))
        assertEquals(0, pcm.position())
        native.writeLimit = 6
        assertTrue(sink.handleBuffer(pcm, 1000L, 1))
        assertArrayEquals(bytes(0, 0xFF, 0x7F, 0, 0, 0x80), native.samples.toByteArray())
    }

    @Test
    fun `el cambio de frecuencia espera al último fotograma y el final devuelve el DAC`() {
        val first = FakeStream()
        val second = FakeStream()
        val streams = ArrayDeque(listOf(first, second))
        val android = RecordingSink()
        val sink = DeviceAudioSink(android.sink, android.sink, directSink(streams::removeFirst) {}, { true }) { false }
        sink.play()
        sink.configure(config())
        assertTrue(sink.handleBuffer(ByteBuffer.wrap(ByteArray(4)), 1000L, 1))
        sink.configure(config(rate = 96_000))
        val next = ByteBuffer.wrap(ByteArray(4))
        assertFalse(sink.handleBuffer(next, 2000L, 1))
        assertFalse(first.closed)
        assertEquals(0, next.position())
        first.played = 1
        assertTrue(sink.handleBuffer(next, 2000L, 1))
        assertTrue(first.closed)
        assertEquals(96_000, second.config?.sampleRateHz)
        sink.playToEndOfStream()
        assertFalse(sink.isEnded)
        second.played = 1
        sink.playToEndOfStream()
        assertTrue(sink.isEnded)
        assertTrue(second.closed)
    }

    @Test
    fun `recorta el retardo y el relleno gapless y tras un seek solo el relleno`() {
        val format = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setSampleRate(48_000).setChannelCount(2)
            .setPcmEncoding(C.ENCODING_PCM_16BIT).setEncoderDelay(3).setEncoderPadding(2).build()
        for ((trimStart, expected) in listOf(true to (3..7).toList(), false to (0..7).toList())) {
            val native = FakeStream()
            val sink = directSink({ native }) {}
            sink.play()
            assertTrue(sink.start(AudioSink.AudioSinkConfig.Builder(format).build(), 16, trimStart = trimStart))
            val pcm = ByteBuffer.allocate(10 * 4).order(ByteOrder.LITTLE_ENDIAN)
            repeat(10) { pcm.putShort(it.toShort()).putShort(it.toShort()) }
            pcm.flip()
            assertTrue(sink.handleBuffer(pcm, 1000L, 1))
            sink.playToEndOfStream()
            // DAC de 24 bits en 3 bytes: el valor de 16 bits va en los dos bytes altos.
            val sent = native.samples.toByteArray()
            val frames = (0 until sent.size / 6).map { (sent[it * 6 + 1].toInt() and 0xff) or (sent[it * 6 + 2].toInt() shl 8) }
            assertEquals(expected, frames, "trimStart=$trimStart")
        }
    }

    @Test
    fun `publica la ruta de la señal al abrir el DAC y la retira al soltarlo`() {
        val routes = mutableListOf<UsbRouteInfo?>()
        val native = FakeStream()
        val sink = UsbDirectAudioSink(
            supports = { _, _ -> true },
            open = { pcm, bits ->
                val alt = UacDescriptors.parse(UAC2).alts.first()
                val config = checkNotNull(alt.streamConfig(7, pcm.sampleRate, true)).copy(containerBytes = alt.subslotBytes)
                UsbDirectSession.start(IsoStreamFactory { native }, config, alt, {})?.let { UsbDirectOpenResult.Started(it) }
                    ?: UsbDirectOpenResult.Failure.START
            },
            publish = { _, _ -> },
            connected = { true },
            route = { routes += it },
        )
        sink.play()
        assertTrue(sink.start(config(), 16, codec = "FLAC"))
        val info = checkNotNull(routes.single())
        val report = info.report("DAC de prueba", hardwareDb = -18.5, BitPerfectVerification.VERIFIED)
        assertEquals(
            "FLAC 16 bits / 48 kHz → Driver USB de Ondara → USB 2.0 isócrono asíncrono → DAC de prueba 24/48 · " +
                "Volumen por hardware −18,5 dB · Bit-perfect verificado ✓",
            app.ondara.core.domain.audio.engine.SignalPathBuilder.summary(report),
        )
        sink.releaseDevice()
        assertNull(routes.last())
        // Float sin profundidad conocida: no se afirma bit a bit.
        assertTrue(sink.start(config(C.ENCODING_PCM_FLOAT), null))
        assertEquals(app.ondara.core.domain.audio.engine.OutputMode.DIRECT, routes.last()?.decision?.mode)
    }

    @Test
    fun `la pista siguiente con el mismo formato sigue la sesion sin vaciar y otra frecuencia la reabre`() {
        val first = FakeStream()
        val second = FakeStream()
        val streams = ArrayDeque(listOf(first, second))
        val android = RecordingSink()
        val sink = DeviceAudioSink(android.sink, android.sink, directSink(streams::removeFirst) {}, { true }) { false }
        sink.play()
        sink.configure(config())
        assertTrue(sink.handleBuffer(ByteBuffer.wrap(ByteArray(8)), 1000L, 1))
        // Siguiente pista, mismo formato: Media3 reconfigura y marca discontinuidad con una marca contigua.
        sink.configure(config())
        sink.handleDiscontinuity()
        assertTrue(sink.handleBuffer(ByteBuffer.wrap(ByteArray(8)), 1041L, 1))
        assertFalse(first.closed)
        // 4 fotogramas estéreo de 16 bits en ranuras de 3 bytes.
        assertEquals(4 * 2 * 3, first.samples.size)
        assertEquals(listOf(second), streams)
        // Otra frecuencia: espera a que suene lo escrito y reabre.
        sink.configure(config(rate = 96_000))
        val next = ByteBuffer.wrap(ByteArray(4))
        assertFalse(sink.handleBuffer(next, 2000L, 1))
        first.played = 4
        assertTrue(sink.handleBuffer(next, 2000L, 1))
        assertTrue(first.closed)
        assertEquals(96_000, second.config?.sampleRateHz)
    }

    @Test
    fun `una discontinuidad real vacia y reancla la posicion`() {
        val native = FakeStream()
        val sink = directSink({ native }) {}
        sink.play()
        assertTrue(sink.start(config(), 16))
        assertTrue(sink.handleBuffer(ByteBuffer.wrap(ByteArray(8)), 1000L, 1))
        sink.handleDiscontinuity()
        assertFalse(sink.handleBuffer(ByteBuffer.wrap(ByteArray(8)), 900_000L, 1))
        native.played = 2
        assertTrue(sink.handleBuffer(ByteBuffer.wrap(ByteArray(8)), 900_000L, 1))
        assertEquals(900_000L, sink.getCurrentPositionUs(false))
    }

    /** SRC simulado ×2 de 16 bits a 24 bits en 3 bytes (repite cada fotograma) con 3 fotogramas de cola. */
    private class DoublingPort : DspPort {
        var tail = 3
        var resets = 0
        var closed = false

        override fun process(input: ByteBuffer, output: ByteBuffer): Int {
            var frames = 0
            while (input.remaining() >= 4) {
                val frame = ByteArray(4).also(input::get)
                repeat(2) {
                    output.put(0).put(frame[0]).put(frame[1]).put(0).put(frame[2]).put(frame[3])
                    frames++
                }
            }
            return frames
        }

        override fun drain(output: ByteBuffer): Int {
            val frames = tail
            repeat(frames * 6) { output.put(0) }
            tail = 0
            return frames
        }

        override fun reset() { resets++ }
        override fun close() { closed = true }
    }

    @Test
    fun `sin la frecuencia en el DAC re-muestrea Ondara a la mejor de la misma familia y lo dice`() {
        val native = FakeStream()
        val port = DoublingPort()
        val opened = mutableListOf<Int>()
        val routes = mutableListOf<UsbRouteInfo?>()
        var state = UsbDirectState()
        val sink = UsbDirectAudioSink(
            supports = { _, _ -> true },
            open = { format, _ ->
                opened += format.sampleRate
                if (format.sampleRate == 44_100) {
                    UsbDirectOpenResult.RateUnsupported(setOf(48_000, 88_200, 96_000))
                } else {
                    val alt = UacDescriptors.parse(UAC2).alts.first()
                    val config = checkNotNull(alt.streamConfig(7, format.sampleRate, true)).copy(containerBytes = alt.subslotBytes)
                    UsbDirectOpenResult.Started(checkNotNull(UsbDirectSession.start(IsoStreamFactory { native }, config, alt, {})))
                }
            },
            publish = { _, s -> state = s },
            connected = { true },
            route = { routes += it },
            dspChain = { port },
        )
        sink.play()
        assertTrue(sink.start(config(rate = 44_100), 16, codec = "FLAC"))
        assertEquals(listOf(44_100, 88_200), opened)
        assertTrue(sink.handleBuffer(ByteBuffer.allocate(100 * 4), 1000L, 1))
        assertEquals(200 * 6, native.samples.size)
        native.played = 200
        // La posición sigue en fotogramas de la fuente (44,1 kHz), uno por debajo de lo consumido hasta que suene
        // la cola del SRC: así el sink no da la pista por terminada antes de tiempo.
        assertEquals(1000L + 99L * 1_000_000 / 44_100, sink.getCurrentPositionUs(false))
        assertEquals(88_200, state.sampleRateHz)
        assertEquals(44_100, state.resampledFromHz)
        assertFalse(state.bitPerfect)
        assertEquals("Controlador propio: re-muestreado por Ondara · 44,1 → 88,2 kHz / 24 bits", state.formatLabel)
        val decision = checkNotNull(routes.last()).decision
        assertEquals(app.ondara.core.domain.audio.engine.OutputMode.PROCESSED, decision.mode)
        assertEquals(88_200, decision.resampleToHz)
        assertEquals(app.ondara.core.domain.audio.engine.LossReason.RATE_UNSUPPORTED, decision.loss)
        // Fin de pista: la cola del SRC también suena antes de terminar.
        sink.playToEndOfStream()
        assertEquals(203 * 6, native.samples.size)
        assertFalse(sink.isEnded)
        native.played = 203
        sink.playToEndOfStream()
        assertTrue(sink.isEnded)
        assertTrue(port.closed)
        assertTrue(native.closed)
    }

    @Test
    fun `sin cadena DSP una frecuencia no admitida vuelve a Android`() {
        val sink = UsbDirectAudioSink(
            supports = { _, _ -> true },
            open = { _, _ -> UsbDirectOpenResult.RateUnsupported(setOf(48_000)) },
            publish = { _, _ -> },
            connected = { true },
            dspChain = { null },
        )
        assertFalse(sink.start(config(rate = 44_100), 16))
        assertEquals(UsbDirectOpenResult.Failure.UNSUPPORTED.message, sink.failure)
    }

    @Test
    fun `lee las frecuencias del reloj UAC2 con GET_RANGE`() {
        val alt = UacDescriptors.parse(UAC2).alts.first()
        val transfer = recordingTransfer { request, data ->
            if (request.request != 0x02) return@recordingTransfer -1
            val reply = ByteBuffer.allocate(2 + 3 * 12).order(ByteOrder.LITTLE_ENDIAN).putShort(3)
            listOf(Triple(44_100, 44_100, 0), Triple(96_000, 96_000, 0), Triple(176_400, 192_000, 15_600))
                .forEach { (min, max, step) -> reply.putInt(min).putInt(max).putInt(step) }
            reply.array().copyInto(data)
            reply.capacity()
        }
        assertEquals(setOf(44_100, 96_000, 176_400, 192_000), transfer.clockRates(alt))
    }

    @Test
    fun `de extremo a extremo el hash de lo que sale por USB confirma o desmiente el bit-perfect`() {
        for (corrupt in listOf(false, true)) {
            val native = HashingIsoStream()
            var state = UsbDirectState()
            val sink = directSink({ native }, hash = true) { state = it }
            sink.play()
            assertTrue(sink.start(config(), 16))
            val pcm = ByteBuffer.wrap(Random(7).nextBytes(9_600 * 4))
            var done = false
            repeat(20) { if (!done) done = sink.handleBuffer(pcm, 1000L, 1) }
            assertTrue(done)
            native.send(frames = 10)
            native.send(frames = 1, flipBit = corrupt)
            native.send()
            sink.getCurrentPositionUs(false)
            val expected = if (corrupt) BitPerfectVerification.MISMATCH else BitPerfectVerification.VERIFIED
            assertEquals(expected, state.verification, "corrupto=$corrupt")
            assertEquals(!corrupt, state.bitPerfect)
            sink.flush()
        }
    }

    @Test
    fun `sin hash en el motor no se inventa una verificación`() {
        val native = HashingIsoStream()
        var state = UsbDirectState()
        val sink = directSink({ native }, { state = it })
        sink.play()
        assertTrue(sink.start(config(), 16))
        assertTrue(sink.handleBuffer(ByteBuffer.wrap(ByteArray(400)), 1000L, 1))
        native.send()
        sink.getCurrentPositionUs(false)
        assertEquals(BitPerfectVerification.NOT_CHECKED, state.verification)
        assertTrue(state.bitPerfect)
    }

    /** DAC simulado que cuenta aperturas, reajustes y liberaciones del USB. */
    private class RetuningDac(val retuneFails: Boolean = false) {
        var opens = 0
        var retunes = 0
        var releases = 0
        val streams = mutableListOf<FakeStream>()
        private val alt = UacDescriptors.parse(UAC2).alts.first()

        private fun session(rate: Int, bits: Int): UsbDirectSession? {
            val config = checkNotNull(alt.streamConfig(7, rate, true)).copy(containerBytes = alt.subslotBytes)
            val stream = FakeStream().also { streams += it }
            return UsbDirectSession.start(
                IsoStreamFactory { stream }, config, alt, { releases++ }, format = UsbStreamFormat(rate, 2, bits),
                retuner = { r, _, b ->
                    retunes++
                    if (retuneFails) UsbDirectOpenResult.Failure.START
                    else session(r, b)?.let { UsbDirectOpenResult.Started(it) } ?: UsbDirectOpenResult.Failure.START
                },
            )
        }

        val sink = UsbDirectAudioSink(
            supports = { _, _ -> true },
            open = { format, bits ->
                opens++
                session(format.sampleRate, bits)?.let { UsbDirectOpenResult.Started(it) } ?: UsbDirectOpenResult.Failure.START
            },
            publish = { _, _ -> },
            connected = { true },
        )
    }

    @Test
    fun `un seek vacia el flujo sin soltar el DAC y la sesion se reutiliza`() {
        val dac = RetuningDac()
        assertTrue(dac.sink.start(config(), 16))
        dac.streams.single().played = 500
        dac.sink.flush()
        assertTrue(dac.sink.start(config(), 16, trimStart = false))
        assertEquals(1, dac.opens)
        assertEquals(0, dac.releases)
        assertEquals(1, dac.streams.size)
        assertEquals(0L, dac.streams.single().played)
        assertFalse(dac.streams.single().closed)
    }

    @Test
    fun `otra frecuencia cambia el ajuste y el reloj sin cerrar la conexion`() {
        val dac = RetuningDac()
        assertTrue(dac.sink.start(config(rate = 48_000), 16))
        assertTrue(dac.sink.start(config(rate = 96_000), 16))
        assertEquals(1, dac.opens)
        assertEquals(1, dac.retunes)
        assertEquals(0, dac.releases)
        assertTrue(dac.streams.first().closed)
        assertEquals(96_000, dac.streams.last().config?.sampleRateHz)
        dac.sink.releaseDevice()
        assertEquals(1, dac.releases)
    }

    @Test
    fun `si el reajuste falla se suelta el DAC una vez y se reabre desde cero`() {
        val dac = RetuningDac(retuneFails = true)
        assertTrue(dac.sink.start(config(rate = 48_000), 16))
        assertTrue(dac.sink.start(config(rate = 96_000), 16))
        assertEquals(1, dac.retunes)
        assertEquals(1, dac.releases)
        assertEquals(2, dac.opens)
    }

    private fun directSink(open: () -> IsoStream, publish: (UsbDirectState) -> Unit) = directSink(open, hash = false, publish)

    private fun directSink(open: () -> IsoStream, hash: Boolean, publish: (UsbDirectState) -> Unit) = UsbDirectAudioSink(
        supports = { _, _ -> true },
        open = { pcm, bits ->
            val alt = UacDescriptors.parse(UAC2).alts.first()
            val config = checkNotNull(alt.streamConfig(7, pcm.sampleRate, true))
                .copy(containerBytes = alt.subslotBytes, hashValidBits = if (hash) bits else 0)
            val session = UsbDirectSession.start(IsoStreamFactory(open), config, alt, {})
            session?.let { UsbDirectOpenResult.Started(it) } ?: UsbDirectOpenResult.Failure.START
        },
        publish = { _, state -> publish(state) },
        connected = { true },
    )

    private fun configuration(id: Int, descriptors: ByteArray): ByteArray {
        val length = descriptors.size + 9
        return bytes(9, 2, length and 0xff, length shr Byte.SIZE_BITS, 2, id, 0, 0x80, 50) + descriptors
    }

    private fun config(encoding: Int = C.ENCODING_PCM_16BIT, rate: Int = 48_000): AudioSink.AudioSinkConfig =
        AudioSink.AudioSinkConfig.Builder(
            Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setSampleRate(rate).setChannelCount(2).setPcmEncoding(encoding).build(),
        ).build()

    private fun convert(input: ByteArray, pcm: UsbPcm, width: Int, bits: Int): ByteArray {
        val samples = input.size / pcm.bytes
        val output = ByteBuffer.allocate(samples * width)
        repackUsbPcm(ByteBuffer.wrap(input), output, pcm, samples, width, bits)
        return output.array()
    }

    private fun recordingTransfer(handler: (UacRequest, ByteArray) -> Int) = object : UsbControlTransfer {
        val calls = mutableListOf<UacRequest>()

        override fun transfer(request: UacRequest, data: ByteArray): Int {
            calls += request
            return handler(request, data)
        }
    }

    private class RecordingSink {
        var buffer: Pair<Int, Long>? = null
        val sink = Proxy.newProxyInstance(AudioSink::class.java.classLoader, arrayOf(AudioSink::class.java)) { _, method, args ->
            when (method.name) {
                "handleBuffer" -> {
                    val data = args[0] as ByteBuffer
                    buffer = data.position() to args[1] as Long
                    data.position(data.limit())
                    true
                }
                "hasPendingData" -> false
                else -> null
            }
        } as AudioSink
    }

    private class FakeStream(
        var writeLimit: Int = Int.MAX_VALUE,
        private val started: Boolean = true,
    ) : IsoStream {
        var played = 0L
        var failed = false
        var closed = false
        var config: IsoStreamConfig? = null
        val samples = mutableListOf<Byte>()

        override fun start(config: IsoStreamConfig): Boolean {
            this.config = config
            return started
        }

        override fun write(data: ByteBuffer): Int {
            val accepted = minOf(writeLimit, data.remaining())
            repeat(accepted) { samples += data.get() }
            return accepted
        }
        override fun bufferedBytes() = 0
        override fun playedFrames() = played
        override fun pause() = Unit
        override fun resume() = Unit
        override fun flush() { played = 0L }
        override fun stats() = IsoStreamStats()
        override fun isFailed() = failed
        override fun close() { closed = true }
    }

    private companion object {
        fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

        val UAC1 = bytes(
            9, 4, 0, 0, 0, 1, 1, 0, 0,
            12, 0x24, 2, 1, 1, 1, 0, 2, 3, 0, 0, 0,
            10, 0x24, 6, 3, 1, 1, 3, 0, 0, 0,
            9, 0x24, 3, 4, 1, 3, 0, 3, 0,
            9, 4, 1, 1, 1, 1, 2, 0, 0,
            7, 0x24, 1, 1, 1, 1, 0,
            11, 0x24, 2, 1, 2, 2, 16, 1, 0x80, 0xBB, 0,
            9, 5, 1, 9, 192, 0, 1, 0, 0,
            7, 0x25, 1, 1, 0, 0, 0,
        )

        val UAC2 = bytes(
            9, 4, 2, 0, 0, 1, 1, 0x20, 0,
            8, 0x24, 0x0A, 0x27, 3, 3, 0, 0,
            8, 0x24, 0x0A, 0x29, 3, 3, 0, 0,
            17, 0x24, 2, 5, 1, 1, 0, 0x29, 2, 3, 0, 0, 0, 0, 0, 0, 0,
            18, 0x24, 6, 7, 5, 0x0F, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            12, 0x24, 3, 8, 1, 3, 0, 7, 0x29, 0, 0, 0,
            9, 4, 3, 1, 2, 1, 2, 0x20, 0,
            16, 0x24, 1, 5, 0, 1, 1, 0, 0, 0, 2, 3, 0, 0, 0, 0,
            6, 0x24, 2, 1, 3, 24,
            7, 5, 1, 5, 0, 0x0A, 1,
            7, 5, 0x81, 0x11, 4, 0, 4,
            9, 4, 3, 2, 2, 1, 2, 0x20, 0,
            16, 0x24, 1, 5, 0, 1, 1, 0, 0, 0, 2, 3, 0, 0, 0, 0,
            6, 0x24, 2, 1, 4, 32,
            7, 5, 1, 5, 0, 2, 1,
            7, 5, 0x81, 0x11, 4, 0, 4,
        )
    }
}
