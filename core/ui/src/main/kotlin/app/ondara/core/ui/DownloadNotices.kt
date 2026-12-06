package app.ondara.core.ui

import app.ondara.core.model.DownloadEnqueueResult
import app.ondara.core.model.DownloadRejection

/** Texto para avisar de un lote de descargas recortado o bloqueado, o `null` si entró todo. */
fun DownloadEnqueueResult.notice(): String? = when {
    rejected <= 0 -> null
    reason == DownloadRejection.OFFLINE -> "Modo sin conexión: no se descargó nada"
    reason == DownloadRejection.NO_SPACE -> "Sin espacio: se añadieron $accepted y $rejected no caben"
    reason == DownloadRejection.STORAGE_LIMIT -> "Tope de almacenamiento alcanzado: $rejected sin descargar"
    else -> "Límite de descargas alcanzado: se añadieron $accepted y $rejected no caben"
}
