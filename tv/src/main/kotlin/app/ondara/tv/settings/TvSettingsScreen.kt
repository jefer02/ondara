package app.ondara.tv.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.hilt.navigation.compose.hiltViewModel
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.perf.TvVisualMode
import app.ondara.core.domain.perf.VideoCodec
import app.ondara.core.domain.perf.formatRamGb
import app.ondara.core.domain.perf.nominalRamGb
import app.ondara.core.domain.perf.tvVideoCeiling
import app.ondara.core.model.PerformanceReason
import app.ondara.core.model.PerformanceTier
import app.ondara.core.tvui.ProvideColumnPivot
import app.ondara.core.tvui.TvBackdrop
import app.ondara.core.tvui.TvInfoRow
import app.ondara.core.tvui.TvOptionRow
import app.ondara.core.tvui.TvSpacing
import app.ondara.core.tvui.TvTheme
import app.ondara.core.tvui.rememberFocus
import app.ondara.core.tvui.rememberTvFocusMemory
import app.ondara.tv.TvPerformanceGovernor
import app.ondara.tv.TvPerformanceSnapshot
import app.ondara.tv.accounts.TvAccountActions
import app.ondara.tv.accounts.TvAccountDialog
import app.ondara.tv.accounts.TvAccountDialogs
import app.ondara.tv.accounts.TvAccountKeys
import app.ondara.tv.accounts.TvAccountsState
import app.ondara.tv.accounts.TvAccountsViewModel
import app.ondara.tv.accounts.TvLoginDialog
import app.ondara.tv.accounts.accountsSection
import app.ondara.tv.update.TvUpdateState
import app.ondara.tv.update.TvUpdates
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class TvSettingsViewModel @Inject constructor(
    private val governor: TvPerformanceGovernor,
    private val updates: TvUpdates,
) : ViewModel() {
    val performance = governor.snapshot
    val update = updates.state
    fun setMode(mode: TvVisualMode) = governor.setMode(mode)
    fun checkUpdates() = updates.check(manual = true)

    override fun onCleared() = updates.clearCheck()
}

@Composable
fun TvSettingsScreen(
    version: String,
    onContentReady: () -> Unit,
    onMessage: (String) -> Unit = {},
    viewModel: TvSettingsViewModel = hiltViewModel(),
    accountsViewModel: TvAccountsViewModel = hiltViewModel(),
) {
    val snapshot by viewModel.performance.collectAsStateWithLifecycle()
    val update by viewModel.update.collectAsStateWithLifecycle()
    val accounts by accountsViewModel.state.collectAsStateWithLifecycle()
    val login by accountsViewModel.login.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { onContentReady() }
    LaunchedEffect(accountsViewModel) { accountsViewModel.messages.collect(onMessage) }
    TvSettingsContent(snapshot, version, viewModel::setMode, update, viewModel::checkUpdates, accounts, accountsViewModel.actions)
    login?.let { current ->
        TvLoginDialog(
            current,
            onSession = accountsViewModel::sessionFound,
            onFailed = accountsViewModel::loginFailed,
            onRetry = accountsViewModel::retryLogin,
            onClose = accountsViewModel::closeLogin,
        )
    }
}

/**
 * Ajustes: cuentas (primero: es lo que cambia la música que ves), calidad visual (Automático, Alto, Medio, Bajo) con el
 * nivel que se está usando y por qué, lo que se midió del televisor, actualización y versión. Al entrar, el foco va a
 * la primera acción de Cuentas.
 */
@Composable
fun TvSettingsContent(
    snapshot: TvPerformanceSnapshot,
    version: String,
    onMode: (TvVisualMode) -> Unit,
    update: TvUpdateState = TvUpdateState.Idle,
    onCheckUpdates: () -> Unit = {},
    accounts: TvAccountsState = TvAccountsState(),
    accountActions: TvAccountActions = TvAccountActions(),
) {
    val memory = rememberTvFocusMemory()
    var dialog by remember { mutableStateOf<TvAccountDialog?>(null) }
    val entryKey = TvAccountKeys.rows(accounts.accounts).first()
    // «hace 5 min» se recalcula cuando cambia algo de la sincronización; no hace falta un reloj que recomponga.
    val now = remember(accounts.lastSyncAt, accounts.sync, accounts.syncQueued) { System.currentTimeMillis() }
    TvBackdrop(null) {
        ProvideColumnPivot(0.25f) {
            LazyColumn(
                state = rememberLazyListState(),
                modifier = Modifier
                    .fillMaxSize()
                    .focusProperties { onEnter = { if (!memory.restore()) memory.focus(entryKey) } }
                    .focusGroup(),
                contentPadding = PaddingValues(
                    start = TvSpacing.contentStart,
                    end = TvSpacing.safeHorizontal,
                    top = TvSpacing.safeVertical,
                    bottom = TvSpacing.safeVertical + 40.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item(key = "title") {
                    Text("Ajustes", style = TvTheme.type.display, color = OndaraTheme.colors.onBackground)
                    Spacer(Modifier.height(24.dp))
                }
                accountsSection(accounts, accountActions, memory, now) { dialog = it }
                item(key = "visual-header") {
                    Spacer(Modifier.height(28.dp))
                    Section("Calidad visual", "Si la calidad visual y la fluidez chocan, gana la fluidez. El audio nunca cambia.")
                }
                TvVisualMode.entries.forEach { mode ->
                    item(key = mode.name) {
                        TvOptionRow(
                            title = mode.label,
                            description = mode.description,
                            selected = snapshot.mode == mode,
                            onClick = { onMode(mode) },
                            modifier = Modifier.widthIn(max = 760.dp).rememberFocus(memory, mode.name),
                        )
                    }
                }
                item(key = "current") {
                    Column(Modifier.widthIn(max = 760.dp).padding(top = 12.dp)) {
                        TvInfoRow("Nivel en uso", snapshot.status.tier.tvLabel)
                        TvInfoRow("Motivo", snapshot.status.reason.tvLabel(snapshot.mode))
                        snapshot.status.jankPercent?.let { TvInfoRow("Tirones en la última medición", "${it.toInt()} %") }
                    }
                }
                item(key = "device-header") {
                    Spacer(Modifier.height(28.dp))
                    Section("Este televisor", "Lo que Ondara midió para elegir los efectos.")
                }
                item(key = "device") { DeviceInfo(snapshot) }
                item(key = "update-header") {
                    Spacer(Modifier.height(28.dp))
                    Section("Actualización", "Ondara TV se actualiza desde los releases oficiales, como la app del teléfono.")
                }
                item(key = "update") {
                    TvOptionRow(
                        title = "Buscar actualizaciones",
                        description = update.settingsLine(version),
                        onClick = onCheckUpdates,
                        role = Role.Button,
                        modifier = Modifier.widthIn(max = 760.dp).rememberFocus(memory, "update"),
                    )
                }
                connectedPhonesSection(memory)
                item(key = "about-header") {
                    Spacer(Modifier.height(28.dp))
                    Section("Acerca de", null)
                }
                item(key = "about") {
                    Column(Modifier.widthIn(max = 760.dp)) {
                        TvInfoRow("Versión", version)
                        TvInfoRow("Licencia", "GPL-3.0")
                        TvInfoRow("Autor", "Jeferson Manuel Morillo Vallejo")
                    }
                }
            }
        }
    }
    TvAccountDialogs(dialog, accounts, accountActions) { dialog = null }
}

/** Lo que se ve bajo «Buscar actualizaciones»; los pasos con diálogo dicen que hay una versión en curso. */
private fun TvUpdateState.settingsLine(version: String): String = when (this) {
    TvUpdateState.Checking -> "Buscando…"
    TvUpdateState.UpToDate -> "Ondara TV está al día (versión $version)."
    TvUpdateState.CheckFailed -> "No se pudo comprobar. Revisa la conexión del televisor e inténtalo de nuevo."
    is TvUpdateState.Downloading -> "Descargando ${update.version}: ${(progress * 100).toInt()} %"
    is TvUpdateState.Available -> "Ondara TV ${update.version} está disponible."
    is TvUpdateState.NeedsPermission, is TvUpdateState.Installing -> "Actualización descargada, lista para instalar."
    is TvUpdateState.Failed -> message
    TvUpdateState.Idle -> "Versión instalada: $version. Se comprueba sola al abrir la app."
}

@Composable
private fun Section(title: String, body: String?) {
    Column(Modifier.widthIn(max = 760.dp).padding(bottom = 10.dp)) {
        Text(title, style = TvTheme.type.title, color = OndaraTheme.colors.onBackground)
        if (body != null) Text(body, style = TvTheme.type.secondary, color = OndaraTheme.colors.onMuted)
    }
}

@Composable
private fun DeviceInfo(snapshot: TvPerformanceSnapshot) {
    val hw = snapshot.hardware ?: return
    val video = tvVideoCeiling(hw.decoders)
    Column(Modifier.widthIn(max = 760.dp)) {
        if (hw.model.isNotBlank()) TvInfoRow("Modelo", hw.model)
        val nominal = nominalRamGb(hw.totalRamBytes)
        TvInfoRow("Memoria", "${formatRamGb(nominal)} · ${hw.availableRamBytes / MIB} MB libres al abrir" + if (hw.lowRam) " · equipo de poca memoria" else "")
        TvInfoRow("Procesador", listOf(hw.soc.ifBlank { null }, "${hw.cores} núcleos").filterNotNull().joinToString(" · "))
        TvInfoRow("Android", "API ${hw.sdk}")
        TvInfoRow("Pantalla", "${hw.refreshHz.toInt()} Hz")
        TvInfoRow(
            "Vídeo por hardware",
            when {
                hw.decoders.isEmpty() -> "Midiendo…"
                !video.canPlayVideo -> "Sin decodificador compatible"
                else -> "${video.codecs.joinToString(", ") { it.label }} · hasta ${video.maxHeight}p a ${video.maxFps} fps"
            },
        )
        TvInfoRow("Prueba de animación", snapshot.probePercent?.let { "${it.toInt()} % de fotogramas lentos" } ?: "Pendiente")
    }
}

private const val MIB = 1024L * 1024L

private val VideoCodec.label: String
    get() = when (this) {
        VideoCodec.H264 -> "H.264"
        VideoCodec.VP9 -> "VP9"
        VideoCodec.HEVC -> "HEVC"
        VideoCodec.AV1 -> "AV1"
    }

val TvVisualMode.label: String
    get() = when (this) {
        TvVisualMode.AUTO -> "Automático"
        TvVisualMode.HIGH -> "Alto"
        TvVisualMode.MEDIUM -> "Medio"
        TvVisualMode.LOW -> "Bajo"
    }

private val TvVisualMode.description: String
    get() = when (this) {
        TvVisualMode.AUTO -> "Según la memoria, una prueba corta y los tirones reales. Baja solo si hace falta."
        TvVisualMode.HIGH -> "Color animado, desenfoque, brillo del foco y clips de fondo."
        TvVisualMode.MEDIUM -> "Degradado fijo, escala y opacidad. Sin desenfoque en vivo."
        TvVisualMode.LOW -> "Fondo sólido y foco con borde y escala. Lo más fluido."
    }

val PerformanceTier.tvLabel: String
    get() = when (this) {
        PerformanceTier.FULL -> "Alto"
        PerformanceTier.LIGHT -> "Medio"
        PerformanceTier.MINIMAL -> "Bajo"
    }

private fun PerformanceReason.tvLabel(mode: TvVisualMode): String = when {
    mode != TvVisualMode.AUTO -> "Elegido en Ajustes"
    this == PerformanceReason.JANK -> "Se detectaron tirones y se bajó un nivel"
    this == PerformanceReason.THERMAL -> "El televisor está muy caliente"
    this == PerformanceReason.BLUR_PROBE -> "Resultado de la prueba de animación"
    this == PerformanceReason.PREVIOUS_SESSION -> "Lo que funcionó en la sesión anterior"
    else -> "Memoria del televisor"
}
