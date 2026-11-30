package app.ondara.playback.audio

import app.ondara.core.domain.audio.engine.OutputKey
import app.ondara.core.domain.audio.engine.VolumeControl
import app.ondara.core.domain.audio.engine.quantizeDb
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DacVolumeTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val range = VolumeControl.Hardware(minDb = -127.0, maxDb = 6.0, resolutionDb = 0.5, hasMute = true)
    private val key = OutputKey.usb(0x262a, 0x9302, "A1")

    @AfterEach fun close() = scope.cancel()

    private class FakeDac(
        override val volumeControl: VolumeControl.Hardware?,
        override val deviceKey: OutputKey?,
        val gate: CountDownLatch? = null,
    ) : DacVolumeTarget {
        val writes = CopyOnWriteArrayList<Double>()
        val mutes = CopyOnWriteArrayList<Boolean>()

        override fun setVolumeDb(db: Double): Double {
            gate?.await(2, TimeUnit.SECONDS)
            writes += db
            return db
        }

        override fun setMute(value: Boolean): Boolean {
            mutes += value
            return value
        }
    }

    private fun controller(remembered: Double? = null, saved: MutableMap<OutputKey, Double> = mutableMapOf()) =
        DacVolumeController(scope, remembered = { remembered }, safeDb = { -30.0 }, remember = { k, db -> saved[k] = db })

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (!condition()) {
            check(System.nanoTime() < deadline) { "tiempo agotado" }
            Thread.sleep(5)
        }
    }

    @Test fun `arranca en nivel seguro antes de sonar`() {
        for ((remembered, expected) in listOf(null to -30.0, -6.0 to -30.0, -42.0 to -42.0, -42.3 to -42.5)) {
            val dac = FakeDac(range, key)
            assertEquals(expected, controller(remembered).attach(dac))
            assertEquals(listOf(expected), dac.writes)
        }
    }

    @Test fun `el mismo DAC conserva el nivel al reabrir y uno nuevo vuelve al nivel seguro`() {
        val c = controller()
        c.attach(FakeDac(range, key))
        c.setUserDb(-12.0)
        val reopened = FakeDac(range, key)
        assertEquals(-12.0, c.attach(reopened))
        c.forget()
        assertEquals(-30.0, c.attach(FakeDac(range, key)))
    }

    @Test fun `sin volumen por hardware no se toca nada`() {
        val dac = FakeDac(null, key)
        val c = controller()
        assertNull(c.attach(dac))
        c.adjust(3)
        assertTrue(dac.writes.isEmpty())
        assertNull(c.state.value.control)
    }

    @Test fun `teclas en la curva perceptual y silencio en el paso cero`() {
        val dac = FakeDac(range, key)
        val c = controller()
        c.attach(dac)
        assertEquals(c.curve.stepFor(-30.0), c.state.value.step)
        // Por debajo de −24 dB la curva va de 2 en 2 dB.
        c.adjust(1)
        waitUntil { dac.writes.last() == -28.0 }
        c.setStep(c.curve.maxStep)
        waitUntil { dac.writes.last() == 0.0 }
        c.setStep(0)
        waitUntil { dac.mutes == listOf(true) }
        assertTrue(c.state.value.muted)
        c.setStep(1)
        waitUntil { dac.mutes == listOf(true, false) }
    }

    @Test fun `las pulsaciones seguidas se coalescen y solo se envia la ultima`() {
        val release = CountDownLatch(1)
        val writes = CopyOnWriteArrayList<Double>()
        val dac = object : DacVolumeTarget {
            override val volumeControl = range
            override val deviceKey = key

            override fun setVolumeDb(db: Double): Double {
                writes += db
                // La segunda transferencia (la primera tecla) se queda colgada como un DAC lento.
                if (writes.size == 2) release.await(2, TimeUnit.SECONDS)
                return db
            }

            override fun setMute(value: Boolean) = value
        }
        val c = controller()
        c.attach(dac)
        c.adjust(1)
        waitUntil { writes.size == 2 }
        repeat(20) { c.adjust(-1) }
        release.countDown()
        val expected = range.quantizeDb(c.state.value.userDb)
        waitUntil { writes.last() == expected }
        Thread.sleep(100)
        // attach + la tecla en curso + solo la última de las 20 pendientes.
        assertEquals(3, writes.size, "escrituras: $writes")
    }

    @Test fun `el preamp por hardware se suma al nivel del usuario dentro del rango`() {
        val dac = FakeDac(range, key)
        val c = controller()
        c.attach(dac)
        c.setUserDb(-10.0)
        waitUntil { dac.writes.last() == -10.0 }
        c.setOffset(6.0)
        waitUntil { dac.writes.last() == -4.0 }
        c.setUserDb(0.0)
        waitUntil { dac.writes.last() == 6.0 }
        c.setOffset(12.0)
        Thread.sleep(50)
        assertEquals(6.0, dac.writes.last())
    }

    @Test fun `recuerda el nivel por DAC`() {
        val saved = mutableMapOf<OutputKey, Double>()
        val c = controller(saved = saved)
        c.attach(FakeDac(range, key))
        c.setUserDb(-17.0)
        waitUntil { saved[key] == -17.0 }
    }

    @Test fun `la sesion es remota solo con driver propio y volumen por hardware`() {
        val withVolume = DacVolumeState(control = range, step = 10, maxStep = 38)
        assertTrue(DacSessionVolume.from(withVolume, claimed = true).remote)
        assertFalse(DacSessionVolume.from(withVolume, claimed = false).remote)
        assertFalse(DacSessionVolume.from(withVolume.copy(control = null), claimed = true).remote)
        assertEquals(10, DacSessionVolume.from(withVolume, claimed = true).step)
    }
}
