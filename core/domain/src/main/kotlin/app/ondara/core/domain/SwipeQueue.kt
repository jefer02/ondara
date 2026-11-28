package app.ondara.core.domain

import kotlin.math.abs

/**
 * Reglas puras del gesto "deslizar a la derecha = reproducir a continuación" (v5). Todo O(1); la UI solo
 * aporta desplazamientos y el estado de la cola.
 */
object SwipeQueueLogic {
    /** Fracción del ancho de la fila que hay que superar para encolar al soltar. */
    const val THRESHOLD = 0.3f

    /** Hasta dónde puede arrastrarse la fila (fracción del ancho); el umbral queda al 60 % de ese recorrido. */
    const val MAX_REVEAL = 0.5f

    /** Umbral posicional para `AnchoredDraggable`, expresado sobre la distancia entre anclas (0 → [MAX_REVEAL]). */
    const val POSITIONAL = THRESHOLD / MAX_REVEAL

    /** Al soltar con desplazamiento [offsetPx] en una fila de [widthPx]: ¿se encola? */
    fun crossed(offsetPx: Float, widthPx: Float): Boolean = widthPx > 0f && offsetPx >= widthPx * THRESHOLD

    /**
     * Un arrastre solo cuenta como horizontal si domina claramente sobre el vertical (pendiente < 1:2). Así el
     * scroll de la lista nunca dispara el gesto.
     */
    fun isHorizontal(dx: Float, dy: Float): Boolean = dx > 0f && abs(dx) > 2f * abs(dy)

    /** Disparo completo: dirección horizontal y umbral superado. */
    fun triggers(dx: Float, dy: Float, widthPx: Float): Boolean = isHorizontal(dx, dy) && crossed(dx, widthPx)

    /** Posición donde queda la canción encolada: justo después de la actual (o la primera si no hay nada). */
    fun insertIndex(currentIndex: Int): Int = (currentIndex + 1).coerceAtLeast(0)

    /**
     * Índice a quitar al pulsar "Deshacer": la posición actual+1 solo si sigue siendo la misma canción
     * (si el usuario ya avanzó o reordenó, deshacer no toca nada). `null` = no hay nada que deshacer.
     */
    fun undoIndex(queueIds: List<String>, currentIndex: Int, songId: String): Int? =
        insertIndex(currentIndex).takeIf { queueIds.getOrNull(it) == songId }

    /**
     * En la propia cola el gesto **mueve** la fila [from] para que suene después de la actual. Devuelve el
     * índice final (semántica de `moveMediaItem`) o `null` si no hay que mover (es la actual o ya es la
     * siguiente). Si la fila está antes de la actual, al sacarla la actual retrocede una posición.
     */
    fun moveTarget(from: Int, currentIndex: Int): Int? {
        val target = if (from < currentIndex) currentIndex else currentIndex + 1
        return target.takeIf { from != currentIndex && from != it }
    }
}
