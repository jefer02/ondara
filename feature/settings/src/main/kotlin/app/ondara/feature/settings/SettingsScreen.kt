package app.ondara.feature.settings

import android.content.pm.ApplicationInfo
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.Label
import app.ondara.core.designsystem.component.OndaraChip
import app.ondara.core.designsystem.component.OndaraSheet
import app.ondara.core.designsystem.component.OndaraSwitch
import app.ondara.core.designsystem.component.ScreenScaffold
import app.ondara.core.designsystem.component.SettingRow
import app.ondara.core.designsystem.component.Skeleton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.PerformanceMode
import app.ondara.core.designsystem.theme.labelEs
import app.ondara.core.model.AudioQuality
import app.ondara.core.model.PerformanceReason
import app.ondara.core.model.PerformanceStatus
import app.ondara.core.ui.CollectEffects
import app.ondara.core.ui.NameDialog
import app.ondara.core.ui.Nav

private enum class Dialog {
    NONE, YT_URL, CSV_NAME, EXPORT_PASSWORD, IMPORT_PASSWORD, EXTENSION,
    STREAM_QUALITY, WIFI_QUALITY, MOBILE_QUALITY, DOWNLOAD_QUALITY, COUNTRY, DOWNLOAD_LIMIT, STORAGE_LIMIT,
}

@Composable
fun SettingsScreen(onNavigate: (Nav) -> Unit, modifier: Modifier = Modifier, viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings = state.settings
    val supportsDither = OndaraTheme.spec.ditherArtwork
    val context = LocalContext.current
    val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    var dialog by remember { mutableStateOf(Dialog.NONE) }
    var pendingCsv by remember { mutableStateOf<String?>(null) }
    var pendingBackup by remember { mutableStateOf<ByteArray?>(null) }
    var exportBytes by remember { mutableStateOf<ByteArray?>(null) }
    fun update(transform: (app.ondara.core.model.UserSettings) -> app.ondara.core.model.UserSettings) = viewModel.onEvent(SettingsEvent.Update(transform))

    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = exportBytes
        if (uri != null && bytes != null) {
            runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } }
                .onSuccess { Toast.makeText(context, "Backup guardado", Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, "No se pudo guardar el backup", Toast.LENGTH_SHORT).show() }
        }
        exportBytes = null
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            pendingBackup = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            // "ONDARA1" al inicio = cifrado: hay que pedir la contraseña.
            val bytes = pendingBackup
            if (bytes != null && String(bytes, 0, minOf(7, bytes.size)) == "ONDARA1") dialog = Dialog.IMPORT_PASSWORD
            else if (bytes != null) viewModel.onEvent(SettingsEvent.ImportBackup(bytes, ""))
        }
    }
    val openCsv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            pendingCsv = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }.getOrNull()
            if (pendingCsv != null) dialog = Dialog.CSV_NAME
        }
    }
    CollectEffects(viewModel.effects) { effect ->
        when (effect) {
            is SettingsEffect.Message -> Toast.makeText(context, effect.text, Toast.LENGTH_LONG).show()
            is SettingsEffect.Navigate -> onNavigate(effect.nav)
            is SettingsEffect.BackupReady -> {
                exportBytes = effect.bytes
                saveBackup.launch("ondara-backup.json")
            }
        }
    }

    ScreenScaffold("Ajustes", modifier, onBack = { onNavigate(Nav.Back) }) {
        state.busy?.let { busy ->
            item(key = "busy", contentType = "progress") {
                Column(Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm)) {
                    Label(busy, color = OndaraTheme.colors.accent)
                    Skeleton(Modifier.padding(top = 6.dp).fillMaxWidth().height(4.dp))
                }
            }
        }
        section("Apariencia")
        item(key = "setting-1", contentType = "setting") {
            SettingRow("Temas", subtitle = "Galería, editor y temas compartidos",
                icon = OndaraIcons.Palette,
                onClick = { onNavigate(Nav.Themes) }) }
        item(key = "appearance", contentType = "setting") {
            Column(Modifier.padding(vertical = OndaraTheme.spacing.xs)) {
                SettingRow("Modo claro u oscuro", subtitle = "En los temas que tienen versión clara, como Ondara", icon = OndaraIcons.Palette)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = OndaraTheme.spacing.screen),
                    horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm),
                ) {
                    listOf("THEME" to "Según el tema", "SYSTEM" to "Sistema", "LIGHT" to "Claro", "DARK" to "Oscuro").forEach { (value, label) ->
                        OndaraChip(label, settings.appearance == value, { update { it.copy(appearance = value) } })
                    }
                }
            }
        }
        item(key = "performance", contentType = "setting") {
            Column(Modifier.padding(vertical = OndaraTheme.spacing.xs)) {
                SettingRow("Modo ligero", subtitle = buildString {
                    append("Nivel: ${state.performance.tier.labelEs}")
                    if (settings.blurProbeJankPercent >= 0f) {
                        append(" · Sonda de desenfoque: %.1f %% de tirones".format(settings.blurProbeJankPercent))
                    }
                }, icon = OndaraIcons.Bolt)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = OndaraTheme.spacing.screen),
                    horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm),
                ) {
                    listOf(
                        PerformanceMode.AUTO to "Automático", PerformanceMode.LITE to "Siempre activo", PerformanceMode.FULL to "Desactivado",
                    ).forEach { (mode, label) ->
                        OndaraChip(label, PerformanceMode.from(settings.performanceMode) == mode, { update { it.copy(performanceMode = mode.name) } })
                    }
                }
                if (debuggable) PerformanceDetails(state.performance)
            }
        }
        item(key = "blur-disabled", contentType = "setting") {
            SettingRow("Desactivar desenfoque", icon = OndaraIcons.Palette) {
                OndaraSwitch(settings.blurDisabled, { value -> update { it.copy(blurDisabled = value) } })
            }
        }
        item(key = "setting-2", contentType = "setting") {
            SettingRow("Showcase de componentes", subtitle = "Todo el sistema de diseño con el tema activo",
                icon = OndaraIcons.Wave,
                onClick = { onNavigate(Nav.Showcase) }) }
        item(key = "setting-3", contentType = "setting") {
            SettingRow("Vibración sutil", subtitle = "Hápticos al reproducir, saltar y deslizar",
                icon = OndaraIcons.Bolt) { OndaraSwitch(settings.haptics, { v -> update { it.copy(haptics = v) } }) } }

        if (supportsDither) {
            item(key = "dither", contentType = "setting") {
                SettingRow("Portadas tramadas",
                icon = OndaraIcons.Palette) {
                    OndaraSwitch(settings.ditherArtwork, { v -> update { it.copy(ditherArtwork = v) } })
                }
            }
        }
        item(key = "player", contentType = "setting") {
            SettingRow("Reproductor", subtitle = "Layout, vídeo de fondo",
                icon = OndaraIcons.Play,
                onClick = { onNavigate(Nav.PlayerSettings) })
        }
        item(key = "translation", contentType = "setting") {
            SettingRow("Traducir letras", subtitle = "Usa el traductor de Google; el texto de la letra se envía a sus servidores",
                icon = OndaraIcons.Translate) {
                OndaraSwitch(settings.translateLyrics, { v -> update { it.copy(translateLyrics = v) } })
            }
        }

        section("Reproducción")
        item(key = "setting-4", contentType = "setting") {
            SettingRow("Calidad de streaming", subtitle = "Wi-Fi: ${qualityLabel(settings.streamQuality)} · Datos: ${qualityLabel(settings.streamQualityMobile)}",
                icon = OndaraIcons.Wave,
                onClick = { dialog = Dialog.STREAM_QUALITY }) }
        item(key = "setting-5", contentType = "setting") {
            SettingRow("Transiciones", icon = OndaraIcons.Shuffle, onClick = { onNavigate(Nav.CrossmixSettings) })
        }
        item(key = "setting-6", contentType = "setting") {
            SettingRow("Normalizar volumen", subtitle = "Iguala la sonoridad entre canciones",
                icon = OndaraIcons.Equalizer) { OndaraSwitch(settings.normalizeVolume, { v -> update { it.copy(normalizeVolume = v) } }) } }
        item(key = "setting-7", contentType = "setting") {
            SettingRow("Saltar silencios",
                icon = OndaraIcons.Next) { OndaraSwitch(settings.skipSilence, { v -> update { it.copy(skipSilence = v) } }) } }
        item(key = "setting-8", contentType = "setting") {
            SettingRow("Ondara Flow", subtitle = "Radio infinita cuando se acaba la cola",
                icon = OndaraIcons.Radio) { OndaraSwitch(settings.ondaraFlow, { v -> update { it.copy(ondaraFlow = v) } }) } }

        item(key = "servers", contentType = "setting") {
            SettingRow("Servidores y extensiones", subtitle = "Navidrome, Jellyfin, Subsonic… streaming sin pérdida",
                icon = OndaraIcons.Library,
                onClick = { onNavigate(Nav.Servers) })
        }
        item(key = "audio-engine", contentType = "setting") {
            SettingRow("Motor de audio", subtitle = state.audioEngineSummary,
                icon = OndaraIcons.Equalizer,
                onClick = { onNavigate(Nav.AudioEngine) })
        }
        item(key = "audio-effects", contentType = "setting") {
            SettingRow("Ecualizador y efectos", subtitle = "Curva por salida de audio, AutoEQ, espacialidad y efectos",
                icon = OndaraIcons.Equalizer,
                onClick = { onNavigate(Nav.AudioEffects) })
        }

        section("Descargas")
        item(key = "download-usage", contentType = "setting") {
            val usage = state.downloads
            val used = android.text.format.Formatter.formatFileSize(context, usage.bytes)
            val count = if (usage.hasSongLimit) "${usage.songs} de ${usage.limitSongs}" else "${usage.songs}"
            val warning = when {
                usage.byteLimitReached -> " · tope de espacio alcanzado"
                usage.songLimitReached -> " · límite alcanzado"
                else -> ""
            }
            SettingRow("Uso de descargas", subtitle = "$count canciones · $used$warning", icon = OndaraIcons.Download)
        }
        item(key = "download-limit", contentType = "setting") {
            SettingRow(
                "Límite de canciones",
                subtitle = if (state.downloads.hasSongLimit) "Hasta ${state.downloads.limitSongs} por dispositivo" else "Sin límite",
                icon = OndaraIcons.Download,
                onClick = { dialog = Dialog.DOWNLOAD_LIMIT },
            )
        }
        item(key = "download-storage-limit", contentType = "setting") {
            SettingRow(
                "Tope de almacenamiento",
                subtitle = if (state.downloads.hasByteLimit) android.text.format.Formatter.formatFileSize(context, state.downloads.limitBytes) else "Sin tope",
                icon = OndaraIcons.Download,
                onClick = { dialog = Dialog.STORAGE_LIMIT },
            )
        }
        item(key = "setting-11", contentType = "setting") {
            SettingRow("Calidad de descarga", subtitle = qualityLabel(settings.downloadQuality),
                icon = OndaraIcons.Download,
                onClick = { dialog = Dialog.DOWNLOAD_QUALITY }) }

        item(key = "download-wifi", contentType = "setting") {
            SettingRow("Solo con Wi-Fi", subtitle = "Descargar en redes sin coste medido", icon = OndaraIcons.Download) {
                OndaraSwitch(settings.downloadsWifiOnly, { value -> update { it.copy(downloadsWifiOnly = value) } })
            }
        }
        item(key = "download-offline", contentType = "setting") {
            SettingRow("Modo sin conexión", subtitle = "Reproduce y navega solo lo descargado; no se usa la red", icon = OndaraIcons.Download) {
                OndaraSwitch(settings.offlineMode, { value -> viewModel.onEvent(SettingsEvent.SetOffline(value)) })
            }
        }
        item(key = "download-auto", contentType = "setting") {
            SettingRow("Descargar «Tus me gusta»", subtitle = "Al marcar el corazón, la canción se descarga sola", icon = OndaraIcons.Heart) {
                OndaraSwitch(settings.autoDownloadLikes, { value -> update { it.copy(autoDownloadLikes = value) } })
            }
        }

        section("Cuentas")
        item(key = "accounts", contentType = "setting") {
            val youtube = state.accounts.youtube.joinToString(", ") { it.name }.ifBlank { "sin conectar" }
            val spotify = state.accounts.spotify?.name ?: "sin conectar"
            SettingRow("Cuentas conectadas", subtitle = "YouTube Music: $youtube · Spotify: $spotify",
                icon = OndaraIcons.Person,
                onClick = { onNavigate(Nav.Account) })
        }
        item(key = "profile", contentType = "setting") {
            SettingRow("Perfil",
                icon = OndaraIcons.Person,
                onClick = { onNavigate(Nav.Profile) })
        }
        if (state.accounts.activeYouTube != null) {
            item(key = "syncLikes", contentType = "setting") {
                SettingRow("Sincronizar Me gusta con YouTube Music",
                icon = OndaraIcons.Star) {
                    OndaraSwitch(settings.syncLikes, { v -> update { it.copy(syncLikes = v) } })
                }
            }
        }
        if (state.accounts.spotify != null) {
            item(key = "unmatched", contentType = "setting") {
                SettingRow("Canciones de Spotify sin coincidencia",
                icon = OndaraIcons.Spotify,
                    onClick = { onNavigate(Nav.Unmatched) })
            }
        }
        section("Importación")
        item { SettingRow("Mostrar tarjeta de importación en Biblioteca", trailing = {
            OndaraSwitch(!settings.importBannerDismissed, { shown -> update { it.copy(importBannerDismissed = !shown) } })
        }) }
        item(key = "setting-12", contentType = "setting") {
            SettingRow("Importar playlist de YouTube Music", subtitle = "Pega el enlace de la playlist",
                icon = OndaraIcons.Import,
                onClick = { dialog = Dialog.YT_URL }) }
        item(key = "setting-13", contentType = "setting") {
            SettingRow("Importar CSV (Spotify / Exportify)", subtitle = "Columnas de título y artista",
                icon = OndaraIcons.Import,
                onClick = { openCsv.launch(arrayOf("text/*", "application/csv", "application/octet-stream")) }) }
        item(key = "setting-14", contentType = "setting") {
            SettingRow("País del contenido", subtitle = "${settings.contentCountry} · idioma ${settings.contentLanguage}",
                icon = OndaraIcons.Home,
                onClick = { dialog = Dialog.COUNTRY }) }
        item(key = "setting-15", contentType = "setting") {
            SettingRow("Servidor de extensión de audio", subtitle = settings.extensionEndpoint.ifBlank { "Desactivado · se usa YouTube" },
                icon = OndaraIcons.Bolt,
                onClick = { dialog = Dialog.EXTENSION }) }

        section("Copia de seguridad")
        item(key = "setting-16", contentType = "setting") {
            SettingRow("Exportar backup", subtitle = "Biblioteca y ajustes en JSON, con cifrado opcional",
                icon = OndaraIcons.Share,
                onClick = { dialog = Dialog.EXPORT_PASSWORD }) }
        item(key = "setting-17", contentType = "setting") {
            SettingRow("Restaurar backup",
                icon = OndaraIcons.Import,
                onClick = { openBackup.launch(arrayOf("application/json", "application/octet-stream", "*/*")) }) }

        item(key = "tutorial", contentType = "setting") {
            SettingRow("Ver tutorial", subtitle = "Los gestos del reproductor, paso a paso",
                icon = OndaraIcons.Play, onClick = { onNavigate(Nav.Tutorial) }) }
        item(key = "updates", contentType = "setting") {
            SettingRow("Buscar actualizaciones", subtitle = "Comprueba si hay una nueva versión de Ondara",
                icon = OndaraIcons.Download,
                onClick = { onNavigate(Nav.CheckUpdates) })
        }
        item(key = "about", contentType = "setting") {
            SettingRow("Acerca de Ondara",
                icon = OndaraIcons.Info,
                onClick = { onNavigate(Nav.About) })
        }
        section("Privacidad")
        item(key = "setting-18", contentType = "setting") {
            SettingRow("Informes de fallos", subtitle = "Desactivado por defecto. Guarda los informes en este dispositivo para consultarlos en Último fallo. Se aplica al reiniciar.",
                icon = OndaraIcons.Check) {
                OndaraSwitch(settings.crashReports, { v -> update { it.copy(crashReports = v) } })
            }
        }
        item(key = "last-crash", contentType = "setting") {
            SettingRow("Último fallo", icon = OndaraIcons.Info, onClick = { onNavigate(Nav.LastCrash) })
        }
        item(key = "setting-19", contentType = "setting") {
            Text(
                "Ondara no incluye telemetría ni anuncios. No aloja contenido: reproduce enlaces públicos de YouTube Music, que pertenecen a sus dueños. " +
                    "Apoya a los artistas. Software libre bajo GPL-3.0.",
                Modifier.padding(OndaraTheme.spacing.screen), style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted, maxLines = 8,
            )
        }
        section("Depuración")
        item(key = "perf-overlay", contentType = "setting") {
            SettingRow("Superposición de FPS y tirones", icon = OndaraIcons.Wave) {
                OndaraSwitch(settings.perfOverlay, { value -> update { it.copy(perfOverlay = value) } })
            }
        }
    }

    when (dialog) {
        Dialog.NONE -> Unit
        Dialog.YT_URL -> NameDialog("Importar de YouTube Music", "Importar", { dialog = Dialog.NONE }, placeholder = "https://music.youtube.com/playlist?list=…") {
            dialog = Dialog.NONE
            viewModel.onEvent(SettingsEvent.ImportYouTube(it))
        }
        Dialog.CSV_NAME -> NameDialog("Nombre de la playlist", "Importar", { dialog = Dialog.NONE }, initial = "Importada de Spotify") { name ->
            dialog = Dialog.NONE
            pendingCsv?.let { viewModel.onEvent(SettingsEvent.ImportCsv(name, it)) }
            pendingCsv = null
        }
        Dialog.EXPORT_PASSWORD -> NameDialog("Exportar backup", "Exportar", { dialog = Dialog.NONE }, placeholder = "Contraseña (opcional)", password = true, allowEmpty = true, text = "Déjala vacía para un JSON sin cifrar.") {
            dialog = Dialog.NONE
            viewModel.onEvent(SettingsEvent.ExportBackup(it))
        }
        Dialog.IMPORT_PASSWORD -> NameDialog("Backup cifrado", "Restaurar", { dialog = Dialog.NONE }, placeholder = "Contraseña", password = true) { password ->
            dialog = Dialog.NONE
            pendingBackup?.let { viewModel.onEvent(SettingsEvent.ImportBackup(it, password)) }
            pendingBackup = null
        }
        Dialog.EXTENSION -> NameDialog("Servidor de extensión", "Guardar", { dialog = Dialog.NONE }, initial = settings.extensionEndpoint,
            placeholder = "https://… (vacío = desactivar)", allowEmpty = true, text = "Debe responder a GET /stream?videoId=…&quality=…") { url ->
            dialog = Dialog.NONE
            update { it.copy(extensionEndpoint = url) }
        }
        Dialog.COUNTRY -> NameDialog("País del contenido", "Guardar", { dialog = Dialog.NONE }, initial = settings.contentCountry, placeholder = "Código ISO, p. ej. CO, MX, ES, US") { code ->
            dialog = Dialog.NONE
            update { it.copy(contentCountry = code.uppercase().take(2)) }
        }
        Dialog.DOWNLOAD_LIMIT -> OndaraSheet({ dialog = Dialog.NONE }, title = "Límite de canciones") {
            listOf(1_000, 5_000, 10_000, 25_000, 0).forEach { limit ->
                SettingRow(
                    if (limit == 0) "Sin límite" else "$limit canciones",
                    subtitle = if (limit == 10_000) "El mismo tope que Spotify por dispositivo" else null,
                    icon = OndaraIcons.Check.takeIf { settings.downloadLimitSongs == limit },
                    onClick = {
                        update { it.copy(downloadLimitSongs = limit) }
                        dialog = Dialog.NONE
                    },
                )
            }
        }
        Dialog.STORAGE_LIMIT -> OndaraSheet({ dialog = Dialog.NONE }, title = "Tope de almacenamiento") {
            listOf(5, 10, 25, 50, 0).forEach { gigabytes ->
                SettingRow(
                    if (gigabytes == 0) "Sin tope" else "$gigabytes GB",
                    icon = OndaraIcons.Check.takeIf { settings.downloadLimitGb == gigabytes },
                    onClick = {
                        update { it.copy(downloadLimitGb = gigabytes) }
                        dialog = Dialog.NONE
                    },
                )
            }
        }
        Dialog.STREAM_QUALITY -> OndaraSheet({ dialog = Dialog.NONE }, title = "Calidad de streaming") {
            SettingRow("Calidad con Wi-Fi", subtitle = qualityLabel(settings.streamQuality), onClick = { dialog = Dialog.WIFI_QUALITY })
            SettingRow("Calidad con datos", subtitle = qualityLabel(settings.streamQualityMobile), onClick = { dialog = Dialog.MOBILE_QUALITY })
        }
        Dialog.WIFI_QUALITY, Dialog.MOBILE_QUALITY, Dialog.DOWNLOAD_QUALITY -> {
            val target = dialog
            val (title, current) = when (target) {
                Dialog.WIFI_QUALITY -> "Calidad con Wi-Fi" to settings.streamQuality
                Dialog.MOBILE_QUALITY -> "Calidad con datos" to settings.streamQualityMobile
                else -> "Calidad de descarga" to settings.downloadQuality
            }
            OndaraSheet({ dialog = Dialog.NONE }, title = title) {
                SettingsViewModel.QUALITIES.forEach { (quality, label, details) ->
                    SettingRow(
                        label, subtitle = details,
                        icon = OndaraIcons.Check.takeIf { quality == current },
                        onClick = {
                            update {
                                when (target) {
                                    Dialog.WIFI_QUALITY -> it.copy(streamQuality = quality)
                                    Dialog.MOBILE_QUALITY -> it.copy(streamQualityMobile = quality)
                                    else -> it.copy(downloadQuality = quality)
                                }
                            }
                            dialog = Dialog.NONE
                        },
                    )
                }
            }
        }
    }
}

internal fun qualityLabel(quality: AudioQuality) = SettingsViewModel.QUALITIES.first { it.quality == quality }.label

internal fun LazyListScope.section(title: String) {
    item(key = "section-$title", contentType = "section") {
        Spacer(Modifier.height(OndaraTheme.spacing.lg))
        Label(title, Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm), color = OndaraTheme.colors.accent)
    }
}

@Composable
private fun PerformanceDetails(status: PerformanceStatus) {
    val reason = when (status.reason) {
        PerformanceReason.USER_DISABLED -> "Desactivado por el usuario"
        PerformanceReason.USER_ALWAYS -> "Siempre activo por elección del usuario"
        PerformanceReason.HARDWARE -> "Características del equipo"
        PerformanceReason.PREVIOUS_SESSION -> "Resultado de la sesión anterior"
        PerformanceReason.BLUR_PROBE -> "Resultado de la sonda de desenfoque"
        PerformanceReason.JANK -> "Tirones sostenidos"
        PerformanceReason.THERMAL -> "Temperatura elevada"
        PerformanceReason.POWER_SAVER -> "Ahorro de batería"
    }
    val automatic = if (status.mode == "AUTO") "Automático activo" else "Automático desactivado"
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val metrics = status.jankPercent?.let {
        String.format(locale, "%.0f %% de fotogramas lentos · p95 %.1f ms", it, status.p95FrameMs)
    } ?: "Esperando fotogramas con interacción"
    val budget = String.format(locale, "%.1f ms", status.frameBudgetMs)
    Text(
        "${status.tier.labelEs} · $reason · $automatic\nRendimiento: $metrics (presupuesto $budget)",
        Modifier.padding(horizontal = OndaraTheme.spacing.screen), style = OndaraTheme.type.caption, maxLines = 5,
    )
}
