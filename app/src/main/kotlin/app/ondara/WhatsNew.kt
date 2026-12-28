package app.ondara

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import app.ondara.core.designsystem.component.OndaraDialog
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.theme.OndaraTheme

/** Novedades de una versión, tal como se muestran tras actualizar. La versión nueva va primero en [RELEASE_NOTES]. */
internal data class ReleaseNotes(val version: String, val code: Int, val items: List<String>)

internal val RELEASE_NOTES = listOf(
    ReleaseNotes(
        "0.3.26", 3026,
        listOf(
            "Nueva app Ondara TV para Android TV, Google TV y Fire TV.",
            "Elige tu TV en el botón de dispositivos y la canción sigue allí en el mismo segundo, como en Spotify.",
            "Lo que buscas y reproduces en el teléfono suena en la TV, sin usar el mando.",
            "Los botones de volumen del teléfono cambian el volumen de la TV.",
            "«Este teléfono» trae la música de vuelta en el punto donde iba.",
            "La app se reconecta sola a la última TV al abrirla.",
        ),
    ),
    ReleaseNotes(
        "0.3.25", 3025,
        listOf(
            "La cola se conserva al cerrar la app y se reanuda en pausa, también desde los auriculares.",
            "Las descargas siguen aunque cierres la app.",
            "Los servidores propios con http:// funcionan, con un aviso antes de conectar.",
            "Restaurar una copia comprueba el archivo antes de tocar nada y, si falla, no cambia tu biblioteca.",
            "Las estadísticas solo cuentan las canciones escuchadas al menos 30 segundos o la mitad.",
            "Las portadas de Subsonic y las copias de seguridad ya no guardan contraseñas.",
            "Las sesiones ya no se cierran por un fallo pasajero del almacén seguro del teléfono.",
        ),
    ),
    ReleaseNotes(
        "0.3.24", 3024,
        listOf(
            "Corregido de verdad «La reproducción falló temporalmente» en 0:00 en todas las canciones: el reproductor se detenía al preparar cada pista por un fallo interno, no por la red.",
        ),
    ),
    ReleaseNotes(
        "0.3.23", 3023,
        listOf(
            "Corregido «La reproducción falló temporalmente» en 0:00: Ondara reconoce al instante los enlaces de YouTube que solo sirven el inicio de la canción y pide otros sin esperas.",
        ),
    ),
    ReleaseNotes(
        "0.3.22", 3022,
        listOf(
            "Corregidas las canciones que seguían quedándose en 0:00 con «La reproducción falló temporalmente» en datos móviles y redes lentas.",
        ),
    ),
    ReleaseNotes(
        "0.3.21", 3021,
        listOf(
            "Corregidas las canciones que se quedaban en 0:00 con «La reproducción falló temporalmente».",
        ),
    ),
    ReleaseNotes(
        "0.3.20", 3020,
        listOf(
            "Corrige el cierre de la aplicación al tocar una canción para reproducirla.",
        ),
    ),
    ReleaseNotes(
        "0.3.19", 3019,
        listOf(
            "Al tocar una canción de Escuchado recientemente o Más escuchado suena solo esa; Ondara Flow sigue si está activado.",
            "El aleatorio de playlists ya no empieza siempre por la primera canción y la cola conserva los duplicados.",
            "Recomendaciones locales a partir de tu historial y tus bibliotecas de YouTube Music y Spotify, con «No me interesa».",
            "Reproducción más estable en redes lentas, rediseño de los temas Cupertino y Spotify y Ajustes con buscador.",
        ),
    ),
    ReleaseNotes(
        "0.3.18", 3018,
        listOf(
            "Ondara Flow ya no repite canciones que escuchaste hace poco al elegir una canción ni en sesiones largas.",
            "Tampoco cuela otra versión de la misma canción (vídeo oficial, letra o audio) en la cola.",
            "Si la radio se queda corta, busca más relacionadas antes de recurrir a tus más escuchadas, ahora mezcladas.",
        ),
    ),
    ReleaseNotes(
        "0.3.17", 3017,
        listOf(
            "Nueva identidad visual: la marca «Espira» en el ícono (también monocromo en Android 13+), la notificación, el widget y el arranque.",
            "En Android 12 o posterior la marca se dibuja al abrir la app.",
            "Cada tema se mueve a su manera; en Ondara la barra de progreso ondula mientras suena.",
            "Me gusta con animación propia de cada tema. Los efectos se reducen en el modo ligero y desaparecen en el mínimo.",
        ),
    ),
    ReleaseNotes(
        "0.3.16", 3016,
        listOf(
            "Nuevo tema Spotify: inicio, búsqueda, biblioteca, playlists y mini-reproductor con su aspecto.",
            "«Tus me gusta» fijada en la biblioteca, con descarga automática al darle al corazón.",
            "Descargas con pausa, límites de espacio y modo sin conexión.",
            "Se mantienen todas las mejoras de reproducción de 0.3.13 (NewPipe, IPv6 y aleatorio).",
        ),
    ),
    ReleaseNotes(
        "0.3.13", 3013,
        listOf(
            "Corregido el cierre de la app al pulsar «Aleatorio» en playlists, álbumes, artistas y la biblioteca.",
            "Corregidas las canciones que se quedaban en 0:00 con «La reproducción falló temporalmente» en redes con IPv6 (datos móviles y algunos wifi).",
        ),
    ),
    ReleaseNotes(
        "0.3.12", 3012,
        listOf(
            "Corregidas las canciones que no sonaban con «La reproducción falló temporalmente» o «El contenido no está disponible».",
            "Si una canción no carga, Ondara la reintenta sola y, si sigue fallando, pasa a la siguiente en vez de quedarse parada.",
            "La primera canción al abrir la app ya no da error mientras se prepara la conexión con YouTube.",
        ),
    ),
    ReleaseNotes(
        "0.3.11", 3011,
        listOf(
            "Controla Ondara desde tu reloj (Galaxy Watch y Wear OS): pausa, siguiente y anterior ya funcionan.",
            "El reloj muestra el título, el artista y la portada de la canción de fondo.",
            "El reproductor expandido ocupa toda la pantalla, sin la hora ni la batería. Desliza desde arriba para verlas.",
            "El carrusel de Inicio muestra portadas variadas y propias de cada playlist, álbum o artista.",
            "Al actualizar, Ondara te enseña las novedades de cada versión.",
        ),
    ),
    ReleaseNotes(
        "0.3.10", 3010,
        listOf(
            "Mezclador de sonido y transición automática entre canciones, activada por defecto.",
            "Las canciones con un ritmo compatible se enlazan sincronizando el tempo.",
            "Inicio estrena Replay, un carrusel automático con reproducción aleatoria e importación de música desde tus cuentas.",
            "Ondara se adapta al tamaño de la ventana: pantalla dividida, ventana flotante y tablets.",
            "Reproductor con mejores transiciones, letras que resaltan la línea actual y recuperación del vídeo.",
            "Corregidas las canciones de YouTube que se cortaban a los pocos segundos.",
            "Los controles de la notificación, auriculares y pantalla de bloqueo responden mejor.",
            "Mejor contraste del texto en el tema oscuro e informes de fallos guardados en el teléfono.",
        ),
    ),
)

private const val PREFS = "ondara_whats_new"
private const val SEEN = "seen_version_code"

/** Notas de las versiones posteriores a [seenCode] hasta [installedCode] (la más nueva primero). O(n). */
internal fun pendingNotes(seenCode: Int, installedCode: Int, notes: List<ReleaseNotes> = RELEASE_NOTES): List<ReleaseNotes> =
    notes.filter { it.code in (seenCode + 1)..installedCode }

/**
 * Muestra una vez las novedades tras actualizar. Si la app venía de una versión sin este aviso, enseña también las
 * de la versión anterior. En una instalación nueva no se muestra nada.
 */
@Composable
internal fun WhatsNewPrompt() {
    val context = LocalContext.current
    var notes by remember { mutableStateOf(initialNotes(context)) }
    if (notes.isEmpty()) return
    fun close() {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putInt(SEEN, BuildConfig.VERSION_CODE) }
        notes = emptyList()
    }
    OndaraDialog(
        title = "Novedades de Ondara",
        confirmText = "Entendido",
        dismissText = "Cerrar",
        onDismiss = ::close,
        onConfirm = ::close,
    ) {
        notes.forEachIndexed { index, release ->
            if (index > 0) Spacer(Modifier.height(OndaraTheme.spacing.lg))
            Text("Versión ${release.version}", style = OndaraTheme.type.title)
            Spacer(Modifier.height(OndaraTheme.spacing.sm))
            NoteList(release.items)
        }
    }
}

@Composable
internal fun NoteList(items: List<String>) {
    Column {
        items.forEach { item ->
            Row {
                Text("•", color = OndaraTheme.colors.accent)
                Spacer(Modifier.width(OndaraTheme.spacing.sm))
                Text(item, color = OndaraTheme.colors.onMuted)
            }
            Spacer(Modifier.height(OndaraTheme.spacing.xs))
        }
    }
}

private fun initialNotes(context: Context): List<ReleaseNotes> {
    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    if (prefs.contains(SEEN)) return pendingNotes(prefs.getInt(SEEN, 0), BuildConfig.VERSION_CODE)
    val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
    val updated = info != null && info.lastUpdateTime > info.firstInstallTime
    if (!updated) {
        prefs.edit { putInt(SEEN, BuildConfig.VERSION_CODE) }
        return emptyList()
    }
    // Primera versión con este aviso: también la anterior, cuyas novedades nadie vio.
    return RELEASE_NOTES.filter { it.code <= BuildConfig.VERSION_CODE }.take(2)
}
