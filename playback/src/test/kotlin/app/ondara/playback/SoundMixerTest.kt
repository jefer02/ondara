package app.ondara.playback

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import app.ondara.core.domain.audio.SoundMixerMeter
import app.ondara.core.domain.audio.MixerRoute
import app.ondara.core.model.MixerChannel
import app.ondara.core.model.MixerLayout
import app.ondara.core.model.MixerEffect
import app.ondara.core.model.MixerSlot
import app.ondara.core.model.PerformanceTier
import app.ondara.core.model.SoundMixerSettings
import app.ondara.playback.audio.AndroidAudioPlan
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.sqrt
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@UnstableApi
class SoundMixerTest {
    @Test
    fun `la automatizacion empieza en silencio y cruza con potencia constante`() {
        assertEquals(15_000L, AutomaticFade.triggerAt(20_000, 10_000))
        assertNull(AutomaticFade.triggerAt(20_000, 15_000))
        assertNull(AutomaticFade.triggerAt(5_000, 0))
        assertEquals(0f, AutomaticFade.incoming(0))
        assertEquals(1f, AutomaticFade.outgoing(0))
        assertEquals(sqrt(0.5), AutomaticFade.incoming(2_500).toDouble(), 0.00001)
        assertEquals(sqrt(0.5), AutomaticFade.outgoing(2_500).toDouble(), 0.00001)
        assertEquals(1f, AutomaticFade.incoming(5_000))
        assertEquals(0f, AutomaticFade.outgoing(5_000))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Suppress("CyclomaticComplexMethod") // el proxy cubre los estados de los dos reproductores de la prueba
    @Test
    fun `el automatico espera la siguiente pista preparada o deja seguir la cola`() = runTest {
        for (readyAfter in listOf(1_400L, 3_000L, Long.MAX_VALUE)) {
            val started = testScheduler.currentTime
            val first = MediaItem.Builder().setMediaId("primera").build()
            val second = MediaItem.Builder().setMediaId("segunda").build()
            val outgoing = transitionPlayer { name ->
                when (name) {
                    "getCurrentMediaItem" -> first
                    "getMediaItemAt" -> second
                    "getCurrentMediaItemIndex" -> 0
                    "getNextMediaItemIndex" -> 1
                    "getRepeatMode" -> Player.REPEAT_MODE_OFF
                    "getDuration" -> 10_000L
                    "getCurrentPosition" -> testScheduler.currentTime - started
                    "getPlayWhenReady", "isPlaying", "hasNextMediaItem" -> true
                    "getPlaybackParameters" -> PlaybackParameters.DEFAULT
                    "getVolume" -> 1f
                    "release" -> Unit
                    else -> error("Llamada inesperada a $name")
                }
            }
            var preparedAt = -1L
            var promotedAt = -1L
            var released = false
            val incoming = transitionPlayer { name ->
                when (name) {
                    "getPlaybackState" -> if (testScheduler.currentTime - started - preparedAt >= readyAfter) Player.STATE_READY else Player.STATE_BUFFERING
                    "getPlayerError" -> null
                    "getCurrentPosition" -> 0L
                    "getDuration" -> 10_000L
                    "getPlayWhenReady" -> true
                    "isPlaying" -> false
                    "release" -> { released = true; Unit }
                    else -> error("Llamada inesperada a $name")
                }
            }
            val transition = AutomaticTransition(
                backgroundScope, { outgoing }, { true }, { false },
                { _, _ ->
                    preparedAt = testScheduler.currentTime - started
                    AutomaticTransition.Incoming(incoming) {}
                },
                { _, _ -> promotedAt = testScheduler.currentTime - started },
                {}, {},
            )
            transition.schedule()
            runCurrent()
            advanceTimeBy(4_000)
            runCurrent()
            assertEquals(3_000L, preparedAt)
            assertEquals(-1L, promotedAt)
            advanceTimeBy(6_000)
            runCurrent()
            val expectedPromotion = when (readyAfter) {
                1_400L -> 5_000L
                3_000L -> 6_008L
                else -> -1L
            }
            assertEquals(expectedPromotion, promotedAt)
            assertEquals(readyAfter == Long.MAX_VALUE, released)
            transition.cancel()
            println("Automático simulado: preparación=$preparedAt ms, espera de la fuente=$readyAfter ms, promoción=$promotedAt ms")
        }
    }

    private fun transitionPlayer(call: (String) -> Any?): ExoPlayer =
        Proxy.newProxyInstance(ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java)) { _, method, _ ->
            call(method.name)
        } as ExoPlayer

    @Test
    fun `el fundido manual invalida una precarga anterior y conserva la posicion entrante`() {
        val rate = 16_000
        val head = MixWindow(ShortArray(rate * 4) { 2_000 }, rate, 1, 0)
        val pcm = requireNotNull(prepareFade(head, 20_000_000, 3, equalPower = true))
        val transition = MixTransition()
        val pair = MixPair("actual", "siguiente")
        transition.select(pair.copy(to = "anterior"))
        transition.select(pair)
        transition.publish(pair.copy(to = "anterior"), pcm)
        assertNull(transition.selection.armed)
        transition.publish(pair, pcm)

        val format = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setSampleRate(rate).setChannelCount(1).setPcmEncoding(C.ENCODING_PCM_16BIT).build()
        val sink = SinkMix(transition)
        sink.stream(0, pair.from)
        val tail = ByteBuffer.allocate(rate * 3 * 2).order(ByteOrder.nativeOrder())
        sink.buffer(tail, pcm.cueUs, format)
        transition.select(MixPair(pair.to, "tercera"))
        sink.offsetUs = 20_000_000
        sink.stream(sink.offsetUs, pair.to)
        val next = ByteBuffer.allocate(rate * 4 * 2)
        sink.buffer(next, sink.offsetUs, format)
        assertEquals(rate * 3 * 2, next.position())
    }

    @Test
    fun `el primer frame tras el fundido continúa la señal sin silencio con ambos estados del mezclador`() {
        val rate = 48_000
        val overlapFrames = 48
        val entrada = ShortArray(96) { (4000 + it * 10).toShort() }
        for ((enabled, equalPower) in listOf(false to false, true to false, false to true, true to true)) {
            val transition = MixTransition()
            val pair = MixPair("saliente", "entrante")
            transition.select(pair)
            val cue = 1_999_000L
            val boundary = 2_000_000L
            transition.publish(pair, PreparedMix(cue, boundary, MixWindow(entrada, rate, 1, 0), equalPower))
            val layout = MixerLayout(listOf(MixerChannel(0, input = true, gainDb = -6.0206f)))
            MixerSinkFixture(SoundMixerSettings(enabled, layout), mix = SinkMix(transition)).use { fixture ->
                val sink = fixture.sink
                sink.registerMixStream(0, pair.from)
                sink.registerMixStream(boundary, pair.to)
                fixture.write(fixture.pcm(*IntArray(overlapFrames) { 2000 }), cue)
                transition.select(MixPair(pair.to, "tercera"))
                sink.setOutputStreamOffsetUs(boundary)
                sink.configure(fixture.config)
                fixture.write(fixture.pcm(*entrada.take(24).map(Short::toInt).toIntArray()), boundary)
                fixture.write(fixture.pcm(*entrada.drop(24).map(Short::toInt).toIntArray()), boundary + 500)
                val gain = if (enabled) 2 else 1
                assertEquals(overlapFrames + entrada.size - overlapFrames, fixture.samples.size)
                assertEquals(entrada.drop(overlapFrames).map { it.toInt() / gain }, fixture.samples.drop(overlapFrames))
                assertTrue(fixture.samples.all { it != 0 })
                assertEquals(boundary + 1_000, fixture.writes.last().second)
                assertEquals(1, fixture.configurations)
                assertEquals(0, fixture.flushes)
            }
        }
    }

    @Test
    fun `un seek o un periodo inesperado no heredan el avance de la mezcla`() {
        val rate = 48_000
        val format = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setSampleRate(rate).setChannelCount(1).setPcmEncoding(C.ENCODING_PCM_16BIT).build()
        val mix = MixWindow(ShortArray(96) { 4000 }, rate, 1, 0)
        val end = 1_000_000L
        val pair = MixPair("primera", "segunda")
        for (seek in listOf(false, true)) {
            val transition = MixTransition()
            val sink = SinkMix(transition)
            transition.select(pair)
            transition.publish(pair, PreparedMix(999_000, end, mix, false))
            sink.stream(0, pair.from)
            sink.buffer(ByteBuffer.allocate(96), 999_000, format)
            if (seek) sink.flush()
            sink.offsetUs = end
            sink.stream(end, if (seek) pair.to else "tercera")
            val input = ByteBuffer.allocate(96)
            assertSame(input, sink.buffer(input, end, format))
            assertEquals(0, input.position())
        }
    }

    @Test
    fun `el worker entrega PCM mezclado y descarta el resultado de antes del seek`() {
        val layout = MixerLayout(listOf(MixerChannel(0, input = true, gainDb = -6.0206f)))
        val settings = AtomicReference(SoundMixerSettings(true, layout))
        val stage = SoundMixerStage(settings::get, { PerformanceTier.FULL }, SoundMixerMeter(), { false }, { true })
        val format = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setSampleRate(48_000).setChannelCount(1).setPcmEncoding(C.ENCODING_PCM_16BIT).build()
        fun pcm(sample: Short) = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0)
            putShort(sample)
            flip()
            position(2)
        }
        try {
            stage.setWorkerEnabled(true)
            assertTrue(stage.configure(format, allowed = true))
            val before = pcm(4000)
            assertEquals(2000, awaitPcm(stage, before).short.toInt())
            assertEquals(2, before.position())
            stage.flush()
            val after = pcm(8000)
            assertNull(stage.buffer(after))
            stage.flush()
            val final = pcm(12000)
            assertEquals(6000, awaitPcm(stage, final).short.toInt())
            assertEquals(2, final.position())
            stage.consumed()
            settings.set(SoundMixerSettings(enabled = true))
            val neutral = pcm(123)
            assertSame(neutral, stage.buffer(neutral))
            settings.set(SoundMixerSettings(enabled = false, layout = layout))
            assertSame(neutral, stage.buffer(neutral))
        } finally {
            stage.close()
        }
    }

    @Test
    fun `un worker atrasado conserva PCM reloj y PTS hasta poder escribir el bufer`() = withSink { fixture ->
        val blocked = fixture.blockWorker()
        val input = fixture.pcm(8_000)
        assertFalse(fixture.sink.handleBuffer(input, 120_000, 1))
        assertTrue(blocked.entered.await(3, SECONDS))
        assertFalse(fixture.sink.handleBuffer(input, 120_000, 1))
        assertEquals(0, input.position())
        assertEquals(listOf(2_000 to 20_000L), fixture.writes)
        assertEquals(20_000L, fixture.sink.getCurrentPositionUs(false))
        blocked.resume.countDown()
        fixture.write(input, 120_000)
        assertEquals(listOf(2_000 to 20_000L, 4_000 to 120_000L), fixture.writes)
        assertEquals(input.limit(), input.position())
    }

    @Test
    fun `seek durante el procesamiento descarta PCM y PTS anteriores`() = withSink { fixture ->
        val blocked = fixture.blockWorker()
        assertFalse(fixture.sink.handleBuffer(fixture.pcm(8_000), 120_000, 1))
        assertTrue(blocked.entered.await(3, SECONDS))
        fixture.sink.flush()
        blocked.resume.countDown()
        fixture.write(fixture.pcm(12_000), 400_000)
        assertEquals(listOf(2_000 to 20_000L, 6_000 to 400_000L), fixture.writes)
    }

    @Test
    fun `el cambio de ruta invalida un resultado pendiente con el mismo formato`() = withSink { fixture ->
        val blocked = fixture.blockWorker()
        assertFalse(fixture.sink.handleBuffer(fixture.pcm(8_000), 120_000, 1))
        assertTrue(blocked.entered.await(3, SECONDS))
        fixture.sink.flush()
        fixture.routeAllowsMixer = false
        fixture.sink.configure(fixture.config)
        assertTrue(fixture.sink.handleBuffer(fixture.pcm(9_000), 200_000, 1))
        fixture.routeAllowsMixer = true
        fixture.sink.configure(fixture.config)
        blocked.resume.countDown()
        fixture.write(fixture.pcm(12_000), 400_000)
        assertEquals(listOf(2_000 to 20_000L, 9_000 to 200_000L, 6_000 to 400_000L), fixture.writes)
    }

    @Test
    fun `desactivar el mezclador entrega PCM original e invalida el trabajo aunque se reactive enseguida`() = withSink { fixture ->
        val blocked = fixture.blockWorker()
        val input = fixture.pcm(8_000)
        assertFalse(fixture.sink.handleBuffer(input, 120_000, 1))
        assertTrue(blocked.entered.await(3, SECONDS))
        fixture.setEnabled(false)
        assertTrue(fixture.sink.handleBuffer(input, 120_000, 1))
        fixture.setEnabled(true)
        blocked.resume.countDown()
        fixture.write(fixture.pcm(12_000), 400_000)
        assertEquals(listOf(2_000 to 20_000L, 8_000 to 120_000L, 6_000 to 400_000L), fixture.writes)
    }

    @Test
    fun `la parada de la sesion y release terminan el worker y descartan sus resultados`() = withSink { fixture ->
        val stopped = requireNotNull(fixture.stage.setWorkerEnabled(false))
        stopped.join(3_000)
        assertFalse(stopped.isAlive)
        val worker = requireNotNull(fixture.stage.setWorkerEnabled(true))
        val blocked = fixture.blockWorker()
        assertFalse(fixture.sink.handleBuffer(fixture.pcm(8_000), 120_000, 1))
        assertTrue(blocked.entered.await(3, SECONDS))
        fixture.sink.release()
        blocked.resume.countDown()
        worker.join(3_000)
        assertFalse(worker.isAlive)
        assertNull(fixture.stage.setWorkerEnabled(true))
        assertEquals(listOf(2_000 to 20_000L), fixture.writes)
    }

    @Test
    fun `PCM neutro pasa byte por byte y el fader se activa durante la reproduccion`() {
        val neutral = SoundMixerSettings()
        MixerSinkFixture(neutral).use { fixture ->
            val samples = intArrayOf(-32768, -32000, -1, 0, 1, 16384, 32767)
            val input = fixture.pcm(*samples)
            assertTrue(fixture.sink.handleBuffer(input, 0L, 1))
            assertEquals(samples.toList(), fixture.samples)

            fixture.layout(neutral.layout.edit(MixerChannel.MASTER) { it.copy(gainDb = -6f) })
            fixture.write(fixture.pcm(*IntArray(256) { 16_000 }), 145)
            assertTrue(fixture.samples[samples.size] in 15_900..16_000)
            assertEquals(8019, fixture.samples.last())
            assertEquals(1, fixture.configurations)
            assertEquals(0, fixture.flushes)
        }
    }

    @Test
    fun `habilitar el mezclador sobre un sink ya configurado cambia el siguiente bufer`() {
        val layout = MixerLayout().edit(MixerChannel.MASTER) { it.copy(gainDb = -6.0206f) }
        MixerSinkFixture(SoundMixerSettings(enabled = false, layout = layout)).use { fixture ->
            fixture.write(fixture.pcm(12_000), 0)
            fixture.setEnabled(true)
            fixture.write(fixture.pcm(12_000), 20)
            assertEquals(listOf(12_000, 6_000), fixture.samples)
            assertEquals(1, fixture.configurations)
            assertEquals(0, fixture.flushes)
        }
    }

    @Test
    fun `mute solo envio y efectos llegan al destino`() {
        val input = MixerChannel(0, input = true)
        val aux = MixerChannel(1, input = true, solo = true, gainDb = -6.0206f)
        MixerSinkFixture(SoundMixerSettings(layout = MixerLayout(listOf(input, aux)))).use { fixture ->
            val samples = IntArray(256) { 12_000 }
            fixture.write(fixture.pcm(*samples), 0)
            assertEquals(6_000, fixture.samples.last())
            fixture.layout(MixerLayout(listOf(input.copy(sends = mapOf(1 to 1f)), aux.copy(input = false))))
            fixture.write(fixture.pcm(*samples), 5333)
            assertEquals(6_000, fixture.samples.last())
            fixture.layout(MixerLayout(listOf(input), master = MixerLayout().master.copy(muted = true)))
            fixture.write(fixture.pcm(*samples), 10_666)
            fixture.write(fixture.pcm(*samples), 16_000)
            assertTrue(fixture.samples.takeLast(samples.size).all { it == 0 })
        }
        val lowTone = IntArray(4_800) { (6_000 * sin(2 * PI * 60 * it / 48_000)).roundToInt() }
        val bass = MixerLayout().edit(MixerChannel.MASTER) { it.copy(effects = listOf(MixerSlot(MixerEffect.BASS, 1f))) }
        MixerSinkFixture(SoundMixerSettings(layout = bass)).use { fixture ->
            fixture.write(fixture.pcm(*lowTone), 0)
            assertTrue(fixture.samples.takeLast(800).max() > 6_000)
        }
    }

    @Test
    fun `los medidores se activan sobre PCM transparente sin reconfigurar el sink`() {
        MixerSinkFixture(SoundMixerSettings(), channels = 2).use { fixture ->
            val tone = IntArray(960) {
                (32768 * 10.0.pow(-23.0 / 20) * sin(2 * PI * 997 * (it / 2) / 48_000)).roundToInt()
            }
            assertTrue(fixture.sink.handleBuffer(fixture.pcm(*tone), 0, 1))
            fixture.meter.observe()
            try {
                repeat(100) { block ->
                    val samples = IntArray(960) { index ->
                        (32768 * 10.0.pow(-23.0 / 20) * sin(2 * PI * 997 * (block * 480 + index / 2) / 48_000)).roundToInt()
                    }
                    fixture.write(fixture.pcm(*samples), (block + 1) * 10_000L)
                    assertEquals(samples.toList(), fixture.samples.takeLast(samples.size))
                }
                val reading = requireNotNull(fixture.meter.read())
                val peak = reading.levels[MixerChannel.MASTER].left
                assertEquals(0.0708, peak.toDouble(), 0.001)
                assertEquals(-23.0, reading.loudness.integrated.toDouble(), .15)
                assertEquals(-23.0, reading.loudness.truePeak.toDouble(), .15)
                assertEquals(1, fixture.configurations)
                assertEquals(0, fixture.flushes)
                println("Tono 997 Hz: pico=$peak, LUFS=${reading.loudness.integrated}, dBTP=${reading.loudness.truePeak}")
            } finally {
                fixture.meter.stop()
            }
        }
    }

    @Test
    fun `el limite entre pistas conserva todas las muestras y el reloj con o sin mezclador`() {
        for (enabled in listOf(false, true)) for (nextRate in listOf(48_000, 44_100)) {
            val layout = MixerLayout().edit(MixerChannel.MASTER) { it.copy(gainDb = -6.0206f) }
            MixerSinkFixture(SoundMixerSettings(enabled, layout)).use { fixture ->
                val first = IntArray(480) { 2_000 + it * 2 }
                val second = IntArray(441) { 4_000 + it * 2 }
                fixture.write(fixture.pcm(*first), 0)
                val worker = fixture.stage.setWorkerEnabled(enabled)
                val next = fixture.config.format.buildUpon().setSampleRate(nextRate).setId("siguiente").build()
                fixture.sink.configure(AudioSink.AudioSinkConfig.Builder(next).build())
                val started = System.nanoTime()
                fixture.write(fixture.pcm(*second), 10_000)
                val elapsed = (System.nanoTime() - started) / 1_000.0
                val divisor = if (enabled) 2 else 1
                assertEquals((first + second).map { it / divisor }, fixture.samples)
                assertEquals(listOf(0L, 10_000L), fixture.writes.map { it.second })
                assertEquals(if (nextRate == 48_000) 1 else 2, fixture.configurations)
                assertEquals(0, fixture.flushes)
                assertSame(worker, fixture.stage.setWorkerEnabled(enabled))
                println("Límite 48000→$nextRate Hz, mezclador=$enabled, 921 muestras, 0 perdidas, segundo búfer=$elapsed µs")
            }
        }
    }

    @Test
    fun `cambiar al sink float deja sonar la cola entera del sink anterior`() {
        var pending = true
        val actions = mutableListOf<String>()
        fun sink(name: String) = Proxy.newProxyInstance(AudioSink::class.java.classLoader, arrayOf(AudioSink::class.java)) { _, method, args ->
            when (method.name) {
                "handleBuffer" -> {
                    val buffer = args[0] as ByteBuffer
                    actions += if (name == "float") "float:${buffer.getFloat(buffer.position())}"
                    else "pcm:${buffer.getShort(buffer.position())}"
                    buffer.position(buffer.limit())
                    true
                }
                "hasPendingData" -> name == "pcm" && pending
                "flush", "playToEndOfStream" -> { actions += "$name:${method.name}"; null }
                else -> null
            }
        } as AudioSink
        val output = DeviceAudioSink(sink("float"), sink("pcm"), needsProcessing = { false })
        val integer = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setSampleRate(48_000)
            .setChannelCount(1).setPcmEncoding(C.ENCODING_PCM_16BIT).build()
        val float = integer.buildUpon().setPcmEncoding(C.ENCODING_PCM_FLOAT).build()
        val last = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(123)
            flip()
        }
        val first = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).apply {
            putFloat(0.5f)
            flip()
        }
        try {
            output.configure(AudioSink.AudioSinkConfig.Builder(integer).build())
            assertTrue(output.handleBuffer(last, 0, 1))
            output.configure(AudioSink.AudioSinkConfig.Builder(float).build())
            assertFalse(output.handleBuffer(first, 20, 1))
            assertEquals(0, first.position())
            assertEquals(listOf("pcm:123", "pcm:playToEndOfStream"), actions)
            pending = false
            assertTrue(output.handleBuffer(first, 20, 1))
            assertEquals(listOf("pcm:123", "pcm:playToEndOfStream", "pcm:flush", "float:0.5"), actions)
        } finally {
            output.release()
        }
    }

    @Test
    fun `reset vuelve a configurar el sink aunque el PCM sea del mismo formato`() {
        MixerSinkFixture(SoundMixerSettings()).use { fixture ->
            fixture.write(fixture.pcm(123), 0L)
            fixture.sink.reset()
            fixture.sink.configure(fixture.config)
            fixture.write(fixture.pcm(456), 0L)
            assertEquals(2, fixture.configurations)
            assertEquals(listOf(123, 456), fixture.samples)
        }
    }

    private fun withSink(test: (MixerSinkFixture) -> Unit) {
        val fixture = MixerSinkFixture()
        try {
            fixture.write(fixture.pcm(4_000), 20_000)
            fixture.wakeup.drainPermits()
            test(fixture)
        } finally {
            fixture.sink.release()
            fixture.gate.get()?.resume?.countDown()
        }
    }

    private class WorkerGate {
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
    }

    private class MixerSinkFixture(
        initial: SoundMixerSettings = SoundMixerSettings(
            true, MixerLayout(listOf(MixerChannel(0, input = true, gainDb = -6.0206f))),
        ),
        channels: Int = 1,
        mix: SinkMix? = null,
    ) : AutoCloseable {
        val gate = AtomicReference<WorkerGate?>()
        val wakeup = Semaphore(0)
        val writes = mutableListOf<Pair<Int, Long>>()
        val samples = mutableListOf<Int>()
        val meter = SoundMixerMeter()
        var configurations = 0
        var flushes = 0
        private val settings = AtomicReference(initial)
        var routeAllowsMixer = true
        val config: AudioSink.AudioSinkConfig = AudioSink.AudioSinkConfig.Builder(
            Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW)
                .setSampleRate(48_000).setChannelCount(channels).setPcmEncoding(C.ENCODING_PCM_16BIT).build(),
        ).build()
        val stage = SoundMixerStage(settings::get, { PerformanceTier.FULL }, meter, {
            gate.get()?.let {
                it.entered.countDown()
                check(it.resume.await(3, SECONDS))
            }
            false
        }, { true })
        private val downstream = Proxy.newProxyInstance(AudioSink::class.java.classLoader, arrayOf(AudioSink::class.java)) { _, method, args ->
            when (method.name) {
                "handleBuffer" -> {
                    val buffer = args[0] as ByteBuffer
                    writes += buffer.getShort(buffer.position()).toInt() to (args[1] as Long)
                    while (buffer.hasRemaining()) samples += buffer.short.toInt()
                    true
                }
                "configure" -> { configurations++; null }
                "flush" -> { flushes++; null }
                "getCurrentPositionUs" -> writes.lastOrNull()?.second ?: AudioSink.CURRENT_POSITION_NOT_SET
                "hasPendingData" -> false
                else -> null
            }
        } as AudioSink
        val sink = DeviceAudioSink(
            downstream, downstream, internal = { _, _, _, _ ->
                AndroidAudioPlan(null, if (routeAllowsMixer) MixerRoute.PCM else MixerRoute.DIRECT)
            },
            mix = mix, soundMixer = stage, needsProcessing = { false },
        )

        init {
            sink.setMixerWakeupListener(object : Renderer.WakeupListener {
                override fun onSleep() = Unit
                override fun onWakeup() = wakeup.release()
            })
            stage.setWorkerEnabled(initial.enabled)
            sink.configure(config)
        }

        fun blockWorker() = WorkerGate().also(gate::set)

        fun layout(layout: MixerLayout) { settings.set(settings.get().copy(layout = layout)) }

        fun setEnabled(enabled: Boolean) {
            settings.set(settings.get().copy(enabled = enabled))
            stage.setWorkerEnabled(enabled)
        }

        fun pcm(vararg samples: Int): ByteBuffer = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            samples.forEach { putShort(it.toShort()) }
            flip()
        }

        fun write(input: ByteBuffer, pts: Long) {
            while (!sink.handleBuffer(input, pts, 1)) {
                assertTrue(wakeup.tryAcquire(3, SECONDS), "El worker debe avisar al renderer cuando puede volver a intentar")
            }
        }

        override fun close() = sink.release()
    }

    private fun awaitPcm(stage: SoundMixerStage, input: ByteBuffer): ByteBuffer {
        val deadline = System.nanoTime() + 3_000_000_000L
        do {
            stage.buffer(input)?.let { return it }
            LockSupport.parkNanos(1_000_000L)
        } while (System.nanoTime() < deadline)
        error("El mezclador no devolvió el PCM")
    }

    @Test
    fun `mute solo y fader operan sobre las muestras de salida`() {
        val graph = MixerGraph(48_000, 2, SoundMixerMeter())
        val signal = FloatArray(512) { 0.5f }
        val input = MixerChannel(0, input = true, gainDb = -6.0206f)
        val aux = MixerChannel(1, input = true, solo = true)
        fun sample(layout: MixerLayout): Float {
            graph.update(layout, PerformanceTier.FULL)
            return graph.process(signal, 256)[511]
        }
        assertEquals(0.25f, sample(MixerLayout(listOf(input))), 0.0001f)
        assertEquals(0.5f, sample(MixerLayout(listOf(input, aux))), 0.0001f)
        assertEquals(0f, sample(MixerLayout(listOf(input, aux.copy(muted = true)))), 0.0001f)
        val routed = input.copy(sends = mapOf(1 to 1f))
        assertEquals(0.25f, sample(MixerLayout(listOf(routed, aux.copy(input = false)))), 0.0001f)
        val mutedMaster = MixerChannel(MixerChannel.MASTER, muted = true, sends = emptyMap())
        assertEquals(0f, sample(MixerLayout(listOf(input), mutedMaster)), 0.0001f)
    }
}
