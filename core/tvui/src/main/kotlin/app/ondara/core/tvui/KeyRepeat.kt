package app.ondara.core.tvui

/**
 * Mantener una flecha pulsada genera repeticiones cada ~30–50 ms según el control. Si cada una mueve el foco y anima el
 * desplazamiento, un televisor de 2 GB acumula trabajo y el foco "patina" por detrás del dedo. Se deja pasar como
 * mucho una repetición cada [minIntervalMs] (≈ 14 por segundo): el recorrido sigue siendo continuo y el foco va
 * pegado al control. Las pulsaciones sueltas (repetición 0) nunca se filtran. O(1).
 */
class KeyRepeatThrottle(private val minIntervalMs: Long = DEFAULT_INTERVAL_MS) {
    private var lastKey = -1
    private var lastAt = Long.MIN_VALUE

    /** `true` si el evento de tecla abajo debe procesarse. [nowMs] en tiempo monótono. */
    fun accept(keyCode: Int, repeatCount: Int, nowMs: Long): Boolean {
        if (repeatCount == 0 || keyCode != lastKey || nowMs - lastAt >= minIntervalMs) {
            lastKey = keyCode
            lastAt = nowMs
            return true
        }
        return false
    }

    companion object {
        const val DEFAULT_INTERVAL_MS = 70L
    }
}
