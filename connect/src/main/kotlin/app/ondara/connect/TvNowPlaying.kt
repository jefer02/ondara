package app.ondara.connect

import app.ondara.core.connect.protocol.Track

/**
 * Lo que el teléfono enseña mientras la música suena en un televisor (barra mini y reproductor): todo sale del estado
 * que manda la TV; mientras no llega no se inventa nada ([received] es `false`). `null` = suena en el teléfono y la
 * interfaz es la de siempre. Lógica pura, sin Android (la posición usa el reloj que le pasen).
 */
data class TvNowPlaying(val tv: TvDevice, val reconnecting: Boolean, val remote: RemoteTv?) {
    val received: Boolean get() = remote != null
    val track: Track? get() = remote?.state?.track

    /** Sonando o cargando: el botón muestra «Pausar». */
    val playing: Boolean get() = remote?.state?.let { it.playing || it.buffering } == true
    val durationMs: Long get() = remote?.state?.durationMs ?: 0
    val canNext: Boolean get() = remote?.state?.canNext == true
    val canPrevious: Boolean get() = remote?.state?.canPrevious == true

    /** Indicador tipo Spotify bajo el título. */
    val label: String get() = if (reconnecting) "Reconectando con ${tv.name}…" else "Sonando en ${tv.name}"

    fun positionMs(nowMs: Long): Long = remote?.positionNow(nowMs) ?: 0

    /** 0..1 para la barra de progreso. */
    fun progress(nowMs: Long): Float {
        val duration = durationMs
        return if (duration <= 0) 0f else (positionMs(nowMs).toFloat() / duration).coerceIn(0f, 1f)
    }

    companion object {
        fun of(state: PhoneConnectState, remote: RemoteTv?): TvNowPlaying? {
            val tv = state.targetTv ?: return null
            val reconnecting = state is PhoneConnectState.Connecting
            // Al reconectar el estado anterior ya no vale (la TV pudo cambiar): se espera al nuevo.
            return TvNowPlaying(tv, reconnecting, remote.takeUnless { reconnecting })
        }
    }
}
