package app.ondara.core.domain

import app.ondara.core.model.DownloadRejection
import app.ondara.core.model.DownloadUsage

/**
 * Reglas del límite de descargas, en Kotlin puro para poder probarlas sin Android.
 *
 * Spotify permite 10.000 pistas por dispositivo; aquí el tope es configurable (0 = sin límite) y
 * además se respeta el espacio libre real del teléfono. O(1).
 */
object DownloadLimits {
    const val BYTES_PER_GB = 1024L * 1024 * 1024

    /** Debajo de 1 MiB no se empieza una descarga: evita dejar el sistema sin espacio. */
    const val MIN_FREE_BYTES = 1024L * 1024

    fun byteLimit(gigabytes: Int): Long = if (gigabytes <= 0) 0L else gigabytes.toLong() * BYTES_PER_GB

    /** Canciones nuevas que caben con el límite actual; `Int.MAX_VALUE` si no hay tope. */
    fun freeSlots(usage: DownloadUsage): Int = if (!usage.hasSongLimit) Int.MAX_VALUE else usage.songsLeft

    /**
     * Cuántas de las canciones que aún no tienen fila de descarga se pueden aceptar.
     * Devuelve 0 si no hay espacio o el tope de bytes ya está alcanzado.
     */
    fun acceptedNew(freshSongs: Int, usage: DownloadUsage, freeSpace: Long): Int {
        if (freshSongs <= 0) return 0
        if (freeSpace < MIN_FREE_BYTES) return 0
        if (usage.byteLimitReached) return 0
        return minOf(freshSongs, freeSlots(usage))
    }

    /** Motivo del recorte, para avisar en la UI. */
    fun rejectionOf(usage: DownloadUsage, freeSpace: Long, rejected: Int): DownloadRejection = when {
        rejected <= 0 -> DownloadRejection.NONE
        freeSpace < MIN_FREE_BYTES -> DownloadRejection.NO_SPACE
        usage.hasByteLimit && usage.bytesLeft < MIN_FREE_BYTES -> DownloadRejection.STORAGE_LIMIT
        else -> DownloadRejection.SONG_LIMIT
    }

    /** Presupuesto de bytes para un worker: lo que queda del tope, o `Long.MAX_VALUE`. */
    fun byteBudget(usage: DownloadUsage): Long = if (usage.hasByteLimit) usage.bytesLeft else Long.MAX_VALUE
}
