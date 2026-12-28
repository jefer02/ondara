package app.ondara.core.connect.protocol

/**
 * Límite de intentos de emparejamiento (global: no depende de la IP, que un atacante puede cambiar). Cada intento que
 * no termina bien cuenta: código erróneo, caducado, cancelado en la TV o conexión cortada a medias. Cada
 * [FAILURES_PER_LOCK] fallos seguidos bloquea durante 30 s, y cada bloqueo dobla el anterior hasta 1 h. Un
 * emparejamiento correcto lo reinicia. Con un código nuevo de 6 dígitos por intento, la probabilidad de acertar
 * a ciegas es de 1 entre un millón por intento, y cada intento pone el código en la pantalla de la TV.
 */
class PairingGuard(private val clock: () -> Long) {
    private var failures = 0
    private var locks = 0
    private var lockedUntil = 0L

    /** Milisegundos que faltan para poder intentarlo, o 0. */
    @Synchronized
    fun retryAfterMs(): Long = (lockedUntil - clock()).coerceAtLeast(0)

    @Synchronized
    fun failure() {
        failures++
        if (failures % FAILURES_PER_LOCK == 0) {
            val duration = (FIRST_LOCK_MS shl locks.coerceAtMost(MAX_DOUBLINGS)).coerceAtMost(MAX_LOCK_MS)
            locks++
            lockedUntil = clock() + duration
        }
    }

    @Synchronized
    fun success() {
        failures = 0
        locks = 0
        lockedUntil = 0
    }

    companion object {
        const val FAILURES_PER_LOCK = 5
        const val FIRST_LOCK_MS = 30_000L
        const val MAX_LOCK_MS = 60L * 60 * 1000
        private const val MAX_DOUBLINGS = 7
    }
}
