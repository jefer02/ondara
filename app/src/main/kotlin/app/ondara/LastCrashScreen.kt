package app.ondara

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ondara.core.designsystem.component.ButtonStyle
import app.ondara.core.designsystem.component.OndaraButton
import app.ondara.core.designsystem.component.OndaraDialog
import app.ondara.core.designsystem.component.ScreenScaffold
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.ui.CollectEffects
import app.ondara.core.ui.MviViewModel
import app.ondara.core.ui.Nav
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class LastCrashState(
    val loading: Boolean = true,
    val report: SafeCrashReport? = null,
    val hasFile: Boolean = false,
    val readError: Boolean = false,
    val confirmDelete: Boolean = false,
)

internal enum class LastCrashEvent { REFRESH, COPY, SHARE, ASK_DELETE, CANCEL_DELETE, DELETE }

internal sealed interface LastCrashEffect {
    data class Copy(val text: String) : LastCrashEffect
    data class Share(val text: String) : LastCrashEffect
    data object DeleteFailed : LastCrashEffect
}

@HiltViewModel
internal class LastCrashViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
) : MviViewModel<LastCrashState, LastCrashEvent, LastCrashEffect>(LastCrashState()) {
    private var selectedFile: File? = null

    init {
        load()
    }

    override fun onEvent(event: LastCrashEvent) {
        val current = state.value
        if (current.loading) return
        when (event) {
            LastCrashEvent.REFRESH -> load()
            LastCrashEvent.COPY -> current.report?.let { emit(LastCrashEffect.Copy(it.asText())) }
            LastCrashEvent.SHARE -> current.report?.let { emit(LastCrashEffect.Share(it.asText())) }
            LastCrashEvent.ASK_DELETE -> if (current.hasFile) setState { copy(confirmDelete = true) }
            LastCrashEvent.CANCEL_DELETE -> setState { copy(confirmDelete = false) }
            LastCrashEvent.DELETE -> if (current.confirmDelete) deleteReport()
        }
    }

    private fun load() {
        setState { LastCrashState() }
        viewModelScope.launch { loadLatest() }
    }

    private suspend fun loadLatest() {
        val loaded = withContext(Dispatchers.IO) {
            crashFileOperation {
                val directories = listOfNotNull(context.getExternalFilesDir(null), context.filesDir).map(::crashDirectory)
                val file = latestCrashReport(directories)
                file to file?.let { crashFileOperation { readCrashReport(it) } }
            }
        }
        val file = loaded?.first
        val safeReport = loaded?.second
        selectedFile = file
        setState {
            LastCrashState(
                loading = false,
                report = safeReport,
                hasFile = file != null,
                readError = loaded == null || (file != null && safeReport == null),
            )
        }
    }

    private fun deleteReport() {
        val file = selectedFile ?: return
        val previous = state.value
        setState { LastCrashState() }
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                crashFileOperation { Files.deleteIfExists(file.toPath()) }
            }
            if (deleted == null) {
                setState { previous.copy(confirmDelete = false) }
                emit(LastCrashEffect.DeleteFailed)
            } else {
                loadLatest()
            }
        }
    }
}

private fun <T> crashFileOperation(operation: () -> T): T? = try {
    operation()
} catch (_: IOException) {
    null
} catch (_: SecurityException) {
    null
}

@Composable
internal fun LastCrashScreen(onNavigate: (Nav) -> Unit, viewModel: LastCrashViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    CollectEffects(viewModel.effects) { effect -> handleCrashEffect(context, effect) }

    ScreenScaffold("Último fallo", onBack = { onNavigate(Nav.Back) }) {
        item {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.widthIn(max = 700.dp).fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen),
                    verticalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.md),
                ) {
                    LastCrashContent(state, viewModel::onEvent)
                }
            }
        }
    }
    if (state.confirmDelete) {
        OndaraDialog(
            title = "¿Borrar este informe?",
            text = "Se borrará el informe mostrado. Si hay informes anteriores, podrás consultarlos después.",
            onDismiss = { viewModel.onEvent(LastCrashEvent.CANCEL_DELETE) },
            confirmText = "Borrar",
            onConfirm = { viewModel.onEvent(LastCrashEvent.DELETE) },
        )
    }
}

@Composable
private fun LastCrashContent(state: LastCrashState, onEvent: (LastCrashEvent) -> Unit) {
    val report = state.report
    when {
        state.loading -> Text("Buscando el último informe…")
        state.readError -> Text("No se pudo leer el último informe.")
        report == null -> {
            Text("No hay informes de fallos guardados.", style = OndaraTheme.type.title)
            Text(
                "Para guardar futuros informes, activa «Informes de fallos» en Privacidad y reinicia Ondara.",
                color = OndaraTheme.colors.onMuted,
            )
        }
        else -> {
            Text("Ondara ${report.appVersion ?: "· versión desconocida"}")
            Text("Android ${report.androidVersion ?: "· versión desconocida"}")
            Text(report.exception ?: "Tipo de excepción no disponible", style = OndaraTheme.type.title)
            Text("Los mensajes y las rutas de la traza se ocultan para proteger tus datos.", color = OndaraTheme.colors.onMuted)
        }
    }
    if (!state.loading) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm),
            verticalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm),
        ) {
            if (report != null) {
                OndaraButton("Copiar", { onEvent(LastCrashEvent.COPY) })
                OndaraButton("Compartir", { onEvent(LastCrashEvent.SHARE) }, style = ButtonStyle.TONAL)
            } else {
                OndaraButton("Actualizar", { onEvent(LastCrashEvent.REFRESH) }, style = ButtonStyle.TONAL)
            }
            if (state.hasFile) OndaraButton("Borrar", { onEvent(LastCrashEvent.ASK_DELETE) }, style = ButtonStyle.GHOST)
        }
    }
    if (report != null) Text(report.stack, style = OndaraTheme.type.mono)
}

private fun handleCrashEffect(context: Context, effect: LastCrashEffect) {
    when (effect) {
        is LastCrashEffect.Copy -> {
            when {
                !copyCrashReport(context, effect.text) -> crashToast(context, "No se pudo copiar el informe.")
                Build.VERSION.SDK_INT < 33 -> crashToast(context, "Informe copiado.")
            }
        }
        is LastCrashEffect.Share -> {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, effect.text)
            try {
                context.startActivity(Intent.createChooser(send, "Compartir informe"))
            } catch (_: ActivityNotFoundException) {
                crashToast(context, "No hay una aplicación para compartir el informe.")
            } catch (_: SecurityException) {
                crashToast(context, "No se pudo compartir el informe.")
            }
        }
        LastCrashEffect.DeleteFailed -> crashToast(context, "No se pudo borrar el informe.")
    }
}

private fun copyCrashReport(context: Context, text: String): Boolean {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
    return try {
        clipboard.setPrimaryClip(ClipData.newPlainText("Último fallo", text))
        true
    } catch (_: SecurityException) {
        false
    }
}

private fun crashToast(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}
