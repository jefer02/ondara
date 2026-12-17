package app.ondara.core.domain

import java.util.concurrent.atomic.AtomicLong

/** Medidas locales con reloj monótono. Android instala el destino al arrancar. */
object PerfLog {
    @Volatile var sink: ((String) -> Unit)? = null
    private val sequence = AtomicLong()

    @Volatile private var current: Event? = null

    class Event internal constructor(val id: Long, val songId: String, val start: Long) {
        private val marks = HashSet<String>()

        @Synchronized
        fun once(stage: String) {
            if (marks.add(stage)) record(songId, stage, this)
        }
    }

    fun now() = System.nanoTime() / 1_000_000

    fun begin(songId: String, action: String) {
        if (sink == null) return
        val event = Event(sequence.incrementAndGet(), songId, now())
        current = event
        record(songId, action, event)
    }

    fun event(songId: String?) = current?.takeIf { it.songId == songId }

    fun record(songId: String, stage: String, event: Event? = event(songId), durationMs: Long? = null) {
        sink?.invoke("evento=${event?.id ?: "-"} etapa=$stage desdeToqueMs=${event?.let { now() - it.start } ?: "-"} duracionMs=${durationMs ?: "-"}")
    }
}
