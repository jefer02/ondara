package app.ondara.tv.update

import androidx.compose.runtime.Composable
import app.ondara.core.tvui.TvDialog
import app.ondara.core.tvui.TvDialogAction

/** Acciones del diálogo (las capturas y pruebas pasan unas vacías). */
class TvUpdateActions(
    val download: () -> Unit = {},
    val install: () -> Unit = {},
    val dismiss: () -> Unit = {},
)

/**
 * Pasos de la actualización en un diálogo de TV: oferta con novedades, descarga con porcentaje, permiso para instalar
 * (muchos televisores lo esconden en Ajustes › Seguridad) e instalador de Android. Atrás equivale a «Más tarde».
 */
@Composable
fun TvUpdateDialog(state: TvUpdateState, actions: TvUpdateActions) {
    when (state) {
        is TvUpdateState.Available -> TvDialog(
            title = "Nueva versión de Ondara TV",
            body = buildString {
                append("Ondara TV ${state.update.version} está lista. Se descarga dentro de la app y Android te pedirá confirmar la instalación.")
                if (state.update.notes.isNotEmpty()) {
                    append("\n\nNovedades:")
                    state.update.notes.take(NOTES_MAX).forEach { append("\n• ").append(it) }
                }
            },
            actions = listOf(TvDialogAction("Actualizar", actions.download), TvDialogAction("Más tarde", actions.dismiss)),
            onDismiss = actions.dismiss,
        )
        is TvUpdateState.Downloading -> TvDialog(
            title = "Descargando Ondara TV ${state.update.version}",
            body = "${(state.progress * 100).toInt()} %. Puedes seguir escuchando música mientras tanto.",
            actions = listOf(TvDialogAction("Cancelar", actions.dismiss)),
            onDismiss = actions.dismiss,
        )
        is TvUpdateState.NeedsPermission -> TvDialog(
            title = "Falta un permiso",
            body = "En la pantalla que se abrió, permite a Ondara TV instalar aplicaciones. Si no aparece, búscalo en " +
                "Ajustes del televisor › Seguridad y restricciones › Fuentes desconocidas. Al volver, la instalación sigue sola.",
            actions = listOf(TvDialogAction("Instalar", actions.install), TvDialogAction("Más tarde", actions.dismiss)),
            onDismiss = actions.dismiss,
        )
        is TvUpdateState.Installing -> TvDialog(
            title = "Actualización descargada",
            body = "Confirma la instalación en la ventana de Android. Si la cerraste, pulsa Instalar.",
            actions = listOf(TvDialogAction("Instalar", actions.install), TvDialogAction("Más tarde", actions.dismiss)),
            onDismiss = actions.dismiss,
        )
        is TvUpdateState.Failed -> TvDialog(
            title = "No se pudo actualizar",
            body = state.message,
            actions = listOf(TvDialogAction("Reintentar", actions.download), TvDialogAction("Cerrar", actions.dismiss)),
            onDismiss = actions.dismiss,
        )
        else -> Unit
    }
}

private const val NOTES_MAX = 5
