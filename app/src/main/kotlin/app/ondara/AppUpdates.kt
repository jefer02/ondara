package app.ondara

import app.ondara.core.designsystem.icon.OndaraBrandMark
import android.content.ActivityNotFoundException
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.ondara.core.designsystem.component.OndaraDialog
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.update.ApkFlavor
import app.ondara.core.update.AppUpdate
import app.ondara.core.update.UpdateCheck
import app.ondara.core.update.checkAppUpdate
import app.ondara.core.update.downloadUpdate
import app.ondara.core.update.launchInstaller
import app.ondara.core.update.openInstallPermissionSettings
import java.io.IOException
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal val LocalCheckUpdates = staticCompositionLocalOf<() -> Unit> { {} }

private suspend fun checkAppUpdate(): UpdateCheck =
    checkAppUpdate(BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME, ApkFlavor.PHONE)

private sealed interface UpdateStep {
    data object Offer : UpdateStep
    data class Downloading(val progress: Float) : UpdateStep

    /** Descargado; falta el permiso "Instalar apps desconocidas" o confirmar en el instalador. */
    data class Ready(val apk: File) : UpdateStep
    data class Failed(val message: String) : UpdateStep
}

@Composable
internal fun AppUpdatePrompt(manualRequest: Int = 0) {
    var update by remember { mutableStateOf<AppUpdate?>(null) }
    var check by remember { mutableStateOf<UpdateCheck?>(null) }
    var retry by remember { mutableStateOf(0) }
    var step by remember { mutableStateOf<UpdateStep>(UpdateStep.Offer) }
    var job by remember { mutableStateOf<Job?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(manualRequest, retry) {
        val manual = manualRequest > 0
        if (!manual && !BuildConfig.CHECK_UPDATES) return@LaunchedEffect
        if (update != null) return@LaunchedEffect
        if (manual) check = UpdateCheck.Checking
        val result = checkAppUpdate()
        if (manual && check == null) return@LaunchedEffect
        if (result is UpdateCheck.Available) {
            step = UpdateStep.Offer
            update = result.update
            check = null
        } else {
            check = result.takeIf { manual }
        }
    }

    fun install(apk: File) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            // Android pide autorizar a Ondara una vez; al volver se reintenta la instalación (ON_RESUME).
            step = UpdateStep.Ready(apk)
            openInstallPermissionSettings(context)
            return
        }
        step = UpdateStep.Ready(apk)
        installerLaunched.set(true)
        try {
            launchInstaller(context, apk)
        } catch (_: ActivityNotFoundException) {
            step = UpdateStep.Failed("Este dispositivo no tiene instalador de paquetes disponible.")
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            val ready = step as? UpdateStep.Ready
            if (event == Lifecycle.Event.ON_RESUME && ready != null && context.packageManager.canRequestPackageInstalls() &&
                !installerLaunched.getAndSet(true)
            ) {
                runCatching { launchInstaller(context, ready.apk) }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    UpdateCheckFeedback(check, onClose = { check = null }, onRetry = { check = UpdateCheck.Checking; retry++ })
    val available = update ?: return
    fun start() {
        step = UpdateStep.Downloading(0f)
        installerLaunched.set(false)
        job = scope.launch {
            try {
                val apk = downloadUpdate(context.applicationContext, available) { p -> step = UpdateStep.Downloading(p) }
                install(apk)
            } catch (e: IOException) {
                step = UpdateStep.Failed("No se pudo descargar la actualización (${e.message}). Inténtalo de nuevo.")
            }
        }
    }
    fun close() {
        job?.cancel()
        update = null
    }

    when (val current = step) {
        UpdateStep.Offer -> OndaraDialog(
            title = "Nueva versión disponible",
            text = "Ondara ${available.version} está lista. Se descargará dentro de la app y Android te pedirá confirmar la instalación.",
            confirmText = "Actualizar",
            dismissText = "Más tarde",
            onDismiss = ::close,
            onConfirm = ::start,
        ) {
            OndaraBrandMark(size = 36.dp, color = OndaraTheme.colors.accent, contentDescription = null)
            Spacer(Modifier.height(OndaraTheme.spacing.md))
            if (available.notes.isNotEmpty()) {
                Text("Novedades", style = OndaraTheme.type.title)
                Spacer(Modifier.height(OndaraTheme.spacing.sm))
                NoteList(available.notes)
            }
        }
        is UpdateStep.Downloading -> OndaraDialog(
            title = "Descargando Ondara ${available.version}",
            text = "${(current.progress * 100).toInt()} %",
            confirmText = "Instalar",
            confirmEnabled = false,
            dismissText = "Cancelar",
            onDismiss = ::close,
            onConfirm = {},
        ) {
            UpdateProgress(current.progress)
        }
        is UpdateStep.Ready -> OndaraDialog(
            title = "Actualización descargada",
            text = if (context.packageManager.canRequestPackageInstalls()) {
                "Confirma la instalación en la ventana de Android. Si la cerraste, pulsa Instalar."
            } else {
                "Permite a Ondara «Instalar apps desconocidas» en la pantalla que se abrió y vuelve: la instalación seguirá sola."
            },
            confirmText = "Instalar",
            dismissText = "Más tarde",
            onDismiss = ::close,
            onConfirm = { install(current.apk) },
        )
        is UpdateStep.Failed -> OndaraDialog(
            title = "No se pudo actualizar",
            text = current.message,
            confirmText = "Reintentar",
            dismissText = "Cerrar",
            onDismiss = ::close,
            onConfirm = ::start,
        )
    }
}

/** Evita abrir el instalador dos veces (botón Instalar + regreso de Ajustes). */
private val installerLaunched = AtomicBoolean(false)

@Composable
private fun UpdateProgress(progress: Float) {
    val colors = OndaraTheme.colors
    Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(colors.surfaceHigh)) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(colors.accent))
    }
}

@Composable
private fun UpdateCheckFeedback(check: UpdateCheck?, onClose: () -> Unit, onRetry: () -> Unit) {
    when (check) {
        UpdateCheck.Checking -> OndaraDialog(
            title = "Buscando actualizaciones",
            text = "Consultando la última versión de Ondara…",
            confirmText = "Buscando…", confirmEnabled = false,
            dismissText = "Cerrar", onDismiss = onClose, onConfirm = {},
        )
        UpdateCheck.Current -> OndaraDialog(
            title = "Ondara está al día",
            text = "Versión instalada: ${BuildConfig.VERSION_NAME}. No hay actualizaciones disponibles.",
            confirmText = "Aceptar", onDismiss = onClose, onConfirm = onClose,
        )
        UpdateCheck.Failed -> OndaraDialog(
            title = "No se pudo comprobar",
            text = "No se pudieron consultar las actualizaciones. Comprueba tu conexión e inténtalo de nuevo.",
            confirmText = "Reintentar", dismissText = "Cerrar",
            onDismiss = onClose, onConfirm = onRetry,
        )
        else -> Unit
    }
}
