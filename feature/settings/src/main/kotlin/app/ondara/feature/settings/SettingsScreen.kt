package app.ondara.feature.settings

import app.ondara.core.designsystem.component.OndaraTextField
import androidx.compose.runtime.saveable.rememberSaveable
import app.ondara.core.designsystem.component.OndaraDialog
import app.ondara.core.model.AccountsState
import app.ondara.core.model.PersonalizationSettings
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
import app.ondara.core.model.UserSettings
import app.ondara.core.model.PerformanceReason
import app.ondara.core.model.PerformanceStatus
import app.ondara.core.ui.CollectEffects
import app.ondara.core.ui.NameDialog
import app.ondara.core.ui.Nav

private enum class Dialog {
    NONE, YT_URL, CSV_NAME, EXPORT_PASSWORD, IMPORT_PASSWORD, EXTENSION, EXTENSION_CLEARTEXT,
    STREAM_QUALITY, WIFI_QUALITY, MOBILE_QUALITY, DOWNLOAD_QUALITY, COUNTRY, DOWNLOAD_LIMIT, STORAGE_LIMIT, RESET_TASTE,
}

@Composable
fun SettingsScreen(onNavigate: (Nav) -> Unit, modifier: Modifier = Modifier, viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings = state.settings
    val supportsDither = OndaraTheme.spec.ditherArtwork
    val context = LocalContext.current
    val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    var dialog by remember { mutableStateOf(Dialog.NONE) }
    var query by rememberSaveable { mutableStateOf("") }
    var pendingCsv by remember { mutableStateOf<String?>(null) }
    var pendingBackup by remember { mutableStateOf<ByteArray?>(null) }
    var pendingExtension by remember { mutableStateOf("") }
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
        item(key = "settings-search", contentType = "search") {
            OndaraTextField(
                query, { query = it },
                Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm),
                placeholder = "Buscar en Ajustes", leading = OndaraIcons.Search,
            )
        }
        state.busy?.let { busy ->
            item(key = "busy", contentType = "progress") {
                Column(Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm)) {
                    Label(busy, color = OndaraTheme.colors.accent)
                    Skeleton(Modifier.padding(top = 6.dp).fillMaxWidth().height(4.dp))
                }
            }
        }
        section("Cuentas y fuentes", query)
        setting("accounts", query, "Cuentas conectadas YouTube Music Spotify") {
            val youtube = state.accounts.youtube.joinToString(", ") { it.name }.ifBlank { "sin conectar" }
            val spotify = state.accounts.spotify?.name ?: "sin conectar"
            SettingRow("Cuentas conectadas", subtitle = "YouTube Music: $youtube · Spotify: $spotify",
                icon = OndaraIcons.Person,
                onClick = { onNavigate(Nav.Account) })
        }
        setting("profile", query, "profile Perfil") {
            SettingRow("Perfil",
                icon = OndaraIcons.Person,
                onClick = { onNavigate(Nav.Profile) })
        }
        if (state.accounts.activeYouTube != null) {
            setting("syncLikes", query, "syncLikes Sincronizar Me gusta con YouTube Music") {
                SettingRow("Sincronizar Me gusta con YouTube Music",
                icon = OndaraIcons.Star) {
                    OndaraSwitch(settings.syncLikes, { v -> update { it.copy(syncLikes = v) } })
                }
            }
        }
        if (state.accounts.spotify != null) {
            setting("unmatched", query, "unmatched Canciones de Spotify sin coincidencia") {
                SettingRow("Canciones de Spotify sin coincidencia",
                icon = OndaraIcons.Spotify,
                    onClick = { onNavigate(Nav.Unmatched) })
            }
        }
        setting("servers", query, "servers Servidores y extensiones Navidrome, Jellyfin, Subsonic… streaming sin pérdida") {
            SettingRow("Servidores y extensiones", subtitle = "Navidrome, Jellyfin, Subsonic… streaming sin pérdida",
                icon = OndaraIcons.Library,
                onClick = { onNavigate(Nav.Servers) })
        }

        personalizationSection(query, settings.personalization, state.accounts, { transform ->
            update { it.copy(personalization = transform(it.personalization)) }
        }, onRefresh = { viewModel.onEvent(SettingsEvent.RefreshRecommendations) }, onReset = { dialog = Dialog.RESET_TASTE })

        section("Importación", query)
        setting("import-card", query, "Mostrar tarjeta de importación en Biblioteca") { SettingRow("Mostrar tarjeta de importación en Biblioteca", trailing = {
            OndaraSwitch(!settings.importBannerDismissed, { shown -> update { it.copy(importBannerDismissed = !shown) } })
        }) }
        setting("setting-12", query, "Importar playlist de YouTube Music Pega el enlace de la playlist") {
            SettingRow("Importar playlist de YouTube Music", subtitle = "Pega el enlace de la playlist",
                icon = OndaraIcons.Import,
                onClick = { dialog = Dialog.YT_URL }) }
        setting("setting-13", query, "Importar CSV (Spotify / Exportify) Columnas de título y artista text/*") {
            SettingRow("Importar CSV (Spotify / Exportify)", subtitle = "Columnas de título y artista",
                icon = OndaraIcons.Import,
                onClick = { openCsv.launch(arrayOf("text/*", "application/csv", "application/octet-stream")) }) }
        setting("setting-14", query, "País del contenido") {
            SettingRow("País del contenido", subtitle = "${settings.contentCountry} · idioma ${settings.contentLanguage}",
                icon = OndaraIcons.Home,
                onClick = { dialog = Dialog.COUNTRY }) }
        setting("setting-15", query, "Servidor de extensión de audio Desactivado · se usa YouTube") {
            SettingRow("Servidor de extensión de audio", subtitle = settings.extensionEndpoint.ifBlank { "Desactivado · se usa YouTube" },
                icon = OndaraIcons.Bolt,
                onClick = { dialog = Dialog.EXTENSION }) }

        section("Apariencia", query)
        setting("setting-1", query, "Temas Galería, editor y temas compartidos") {
            SettingRow("Temas", subtitle = "Galería, editor y temas compartidos",
                icon = OndaraIcons.Palette,
                onClick = { onNavigate(Nav.Themes) }) }
        setting("appearance", query, "appearance Modo claro u oscuro En los temas que tienen versión clara, como Ondara") {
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
        setting("performance", query, "performance Modo ligero") {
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
        setting("blur-disabled", query, "blur-disabled Desactivar desenfoque") {
            SettingRow("Desactivar desenfoque", icon = OndaraIcons.Palette) {
                OndaraSwitch(settings.blurDisabled, { value -> update { it.copy(blurDisabled = value) } })
            }
        }
        setting("setting-2", query, "Showcase de componentes Todo el sistema de diseño con el tema activo") {
            SettingRow("Showcase de componentes", subtitle = "Todo el sistema de diseño con el tema activo",
                icon = OndaraIcons.Wave,
                onClick = { onNavigate(Nav.Showcase) }) }
        setting("setting-3", query, "Vibración sutil Hápticos al reproducir, saltar y deslizar") {
            SettingRow("Vibración sutil", subtitle = "Hápticos al reproducir, saltar y deslizar",
                icon = OndaraIcons.Bolt) { OndaraSwitch(settings.haptics, { v -> update { it.copy(haptics = v) } }) } }

        if (supportsDither) {
            setting("dither", query, "dither Portadas tramadas") {
                SettingRow("Portadas tramadas",
                icon = OndaraIcons.Palette) {
                    OndaraSwitch(settings.ditherArtwork, { v -> update { it.copy(ditherArtwork = v) } })
                }
            }
        }
        setting("player", query, "player Reproductor Layout, vídeo de fondo") {
            SettingRow("Reproductor", subtitle = "Layout, vídeo de fondo",
                icon = OndaraIcons.Play,
                onClick = { onNavigate(Nav.PlayerSettings) })
        }
        setting("translation", query, "translation Traducir letras Usa el traductor de Google; el texto de la letra se envía a sus servidores") {
            SettingRow("Traducir letras", subtitle = "Usa el traductor de Google; el texto de la letra se envía a sus servidores",
                icon = OndaraIcons.Translate) {
                OndaraSwitch(settings.translateLyrics, { v -> update { it.copy(translateLyrics = v) } })
            }
        }

        section("Reproducción", query)
        setting("setting-4", query, "Calidad de streaming Wi-Fi datos audio") {
            SettingRow("Calidad de streaming", subtitle = "Wi-Fi: ${settings.streamQualityLabel(wifi = true)} · Datos: ${settings.streamQualityLabel(wifi = false)}",
                icon = OndaraIcons.Wave,
                onClick = { dialog = Dialog.STREAM_QUALITY }) }
        setting("setting-5", query, "Transiciones") {
            SettingRow("Transiciones", icon = OndaraIcons.Shuffle, onClick = { onNavigate(Nav.CrossmixSettings) })
        }
        setting("setting-6", query, "Normalizar volumen Iguala la sonoridad entre canciones") {
            SettingRow("Normalizar volumen", subtitle = "Iguala la sonoridad entre canciones",
                icon = OndaraIcons.Equalizer) { OndaraSwitch(settings.normalizeVolume, { v -> update { it.copy(normalizeVolume = v) } }) } }
        setting("setting-7", query, "Saltar silencios") {
            SettingRow("Saltar silencios",
                icon = OndaraIcons.Next) { OndaraSwitch(settings.skipSilence, { v -> update { it.copy(skipSilence = v) } }) } }
        setting("setting-8", query, "Ondara Flow Radio infinita cuando se acaba la cola") {
            SettingRow("Ondara Flow", subtitle = "Radio infinita cuando se acaba la cola",
                icon = OndaraIcons.Radio) { OndaraSwitch(settings.ondaraFlow, { v -> update { it.copy(ondaraFlow = v) } }) } }

        section("Audio y salida", query)
        setting("audio-engine", query, "Motor de audio salida DAC USB bit-perfect") {
            SettingRow("Motor de audio", subtitle = state.audioEngineSummary,
                icon = OndaraIcons.Equalizer,
                onClick = { onNavigate(Nav.AudioEngine) })
        }
        setting("audio-effects", query, "audio-effects Ecualizador y efectos Curva por salida de audio, AutoEQ, espacialidad y efectos") {
            SettingRow("Ecualizador y efectos", subtitle = "Curva por salida de audio, AutoEQ, espacialidad y efectos",
                icon = OndaraIcons.Equalizer,
                onClick = { onNavigate(Nav.AudioEffects) })
        }

        section("Descargas y almacenamiento", query)
        setting("download-usage", query, "Uso de descargas espacio almacenamiento") {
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
        setting("download-limit", query, "Límite de canciones descargas") {
            SettingRow(
                "Límite de canciones",
                subtitle = if (state.downloads.hasSongLimit) "Hasta ${state.downloads.limitSongs} por dispositivo" else "Sin límite",
                icon = OndaraIcons.Download,
                onClick = { dialog = Dialog.DOWNLOAD_LIMIT },
            )
        }
        setting("download-storage-limit", query, "download-storage-limit Tope de almacenamiento Sin tope") {
            SettingRow(
                "Tope de almacenamiento",
                subtitle = if (state.downloads.hasByteLimit) android.text.format.Formatter.formatFileSize(context, state.downloads.limitBytes) else "Sin tope",
                icon = OndaraIcons.Download,
                onClick = { dialog = Dialog.STORAGE_LIMIT },
            )
        }
        setting("setting-11", query, "Calidad de descarga") {
            SettingRow("Calidad de descarga", subtitle = qualityLabel(settings.downloadQuality),
                icon = OndaraIcons.Download,
                onClick = { dialog = Dialog.DOWNLOAD_QUALITY }) }

        setting("download-wifi", query, "download-wifi Solo con Wi-Fi Descargar en redes sin coste medido") {
            SettingRow("Solo con Wi-Fi", subtitle = "Descargar en redes sin coste medido", icon = OndaraIcons.Download) {
                OndaraSwitch(settings.downloadsWifiOnly, { value -> update { it.copy(downloadsWifiOnly = value) } })
            }
        }
        setting("download-offline", query, "download-offline Modo sin conexión Reproduce y navega solo lo descargado; no se usa la red") {
            SettingRow("Modo sin conexión", subtitle = "Reproduce y navega solo lo descargado; no se usa la red", icon = OndaraIcons.Download) {
                OndaraSwitch(settings.offlineMode, { value -> viewModel.onEvent(SettingsEvent.SetOffline(value)) })
            }
        }
        setting("download-auto", query, "download-auto Descargar «Tus me gusta» Al marcar el corazón, la canción se descarga sola") {
            SettingRow("Descargar «Tus me gusta»", subtitle = "Al marcar el corazón, la canción se descarga sola", icon = OndaraIcons.Heart) {
                OndaraSwitch(settings.autoDownloadLikes, { value -> update { it.copy(autoDownloadLikes = value) } })
            }
        }

        section("Copia de seguridad", query)
        setting("setting-16", query, "Exportar backup Biblioteca y ajustes en JSON, con cifrado opcional") {
            SettingRow("Exportar backup", subtitle = "Biblioteca y ajustes en JSON, con cifrado opcional",
                icon = OndaraIcons.Share,
                onClick = { dialog = Dialog.EXPORT_PASSWORD }) }
        setting("setting-17", query, "Restaurar backup application/json application/octet-stream") {
            SettingRow("Restaurar backup",
                icon = OndaraIcons.Import,
                onClick = { openBackup.launch(arrayOf("application/json", "application/octet-stream", "*/*")) }) }

        section("Privacidad", query)
        setting("setting-18", query, "Informes de fallos Desactivado por defecto. Guarda los informes en este dispositivo para consultarlos en Último fallo. Se aplica al reiniciar.") {
            SettingRow("Informes de fallos", subtitle = "Desactivado por defecto. Guarda los informes en este dispositivo para consultarlos en Último fallo. Se aplica al reiniciar.",
                icon = OndaraIcons.Check) {
                OndaraSwitch(settings.crashReports, { v -> update { it.copy(crashReports = v) } })
            }
        }
        setting("last-crash", query, "last-crash Último fallo") {
            SettingRow("Último fallo", icon = OndaraIcons.Info, onClick = { onNavigate(Nav.LastCrash) })
        }
        if (query.isBlank()) item(key = "setting-19", contentType = "setting") {
            Text(
                "Ondara no incluye telemetría ni anuncios. No aloja contenido: reproduce enlaces públicos de YouTube Music, que pertenecen a sus dueños. " +
                    "Apoya a los artistas. Software libre bajo GPL-3.0.",
                Modifier.padding(OndaraTheme.spacing.screen), style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted, maxLines = 8,
            )
        }

        section("Ayuda e información", query)
        setting("tutorial", query, "tutorial Ver tutorial Los gestos del reproductor, paso a paso") {
            SettingRow("Ver tutorial", subtitle = "Los gestos del reproductor, paso a paso",
                icon = OndaraIcons.Play, onClick = { onNavigate(Nav.Tutorial) }) }
        setting("updates", query, "updates Buscar actualizaciones Comprueba si hay una nueva versión de Ondara") {
            SettingRow("Buscar actualizaciones", subtitle = "Comprueba si hay una nueva versión de Ondara",
                icon = OndaraIcons.Download,
                onClick = { onNavigate(Nav.CheckUpdates) })
        }
        setting("about", query, "about Acerca de Ondara") {
            SettingRow("Acerca de Ondara",
                icon = OndaraIcons.Info,
                onClick = { onNavigate(Nav.About) })
        }

        section("Depuración", query)
        setting("perf-overlay", query, "perf-overlay Superposición de FPS y tirones") {
            SettingRow("Superposición de FPS y tirones", icon = OndaraIcons.Wave) {
                OndaraSwitch(settings.perfOverlay, { value -> update { it.copy(perfOverlay = value) } })
            }
        }
    }

    when (dialog) {
        Dialog.NONE -> Unit
        Dialog.RESET_TASTE -> OndaraDialog(
            "Restablecer perfil musical", { dialog = Dialog.NONE }, "Restablecer",
            {
                dialog = Dialog.NONE
                viewModel.onEvent(SettingsEvent.ResetTaste)
            },
            text = "Las recomendaciones dejarán de usar lo que has escuchado hasta ahora y tus «No me interesa». " +
                "El historial, los favoritos y las playlists no se borran.",
        )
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
            // Una dirección http:// nueva no se guarda sin aceptar antes el aviso de conexión sin cifrar.
            if (isCleartext(url) && !url.trim().equals(settings.extensionEndpoint.trim(), ignoreCase = true)) {
                pendingExtension = url
                dialog = Dialog.EXTENSION_CLEARTEXT
            } else {
                dialog = Dialog.NONE
                update { it.copy(extensionEndpoint = url) }
            }
        }
        Dialog.EXTENSION_CLEARTEXT -> OndaraDialog(
            "Conexión sin cifrar", { dialog = Dialog.NONE }, "Usar sin cifrar",
            {
                dialog = Dialog.NONE
                val url = pendingExtension
                update { it.copy(extensionEndpoint = url) }
            },
            text = CLEARTEXT_WARNING,
        )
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
            SettingRow("Calidad con Wi-Fi", subtitle = settings.streamQualityLabel(wifi = true), onClick = { dialog = Dialog.WIFI_QUALITY })
            SettingRow("Calidad con datos", subtitle = settings.streamQualityLabel(wifi = false), onClick = { dialog = Dialog.MOBILE_QUALITY })
        }
        Dialog.WIFI_QUALITY, Dialog.MOBILE_QUALITY -> {
            val wifi = dialog == Dialog.WIFI_QUALITY
            OndaraSheet({ dialog = Dialog.NONE }, title = if (wifi) "Calidad con Wi-Fi" else "Calidad con datos") {
                StreamQualityRows(settings, wifi, ::update) { dialog = Dialog.NONE }
            }
        }
        Dialog.DOWNLOAD_QUALITY -> OndaraSheet({ dialog = Dialog.NONE }, title = "Calidad de descarga") {
            SettingsViewModel.QUALITIES.forEach { (quality, label, details) ->
                SettingRow(label, subtitle = details, icon = OndaraIcons.Check.takeIf { quality == settings.downloadQuality }, onClick = {
                    update { it.copy(downloadQuality = quality) }
                    dialog = Dialog.NONE
                })
            }
        }
    }
}

internal fun UserSettings.streamQualityLabel(wifi: Boolean): String {
    val automatic = if (wifi) automaticStreamQuality else automaticStreamQualityMobile
    return if (automatic) "Automático" else qualityLabel(if (wifi) streamQuality else streamQualityMobile)
}

@Composable
internal fun StreamQualityRows(
    settings: UserSettings, wifi: Boolean, update: ((UserSettings) -> UserSettings) -> Unit, dismiss: () -> Unit,
) {
    val automatic = if (wifi) settings.automaticStreamQuality else settings.automaticStreamQualityMobile
    val current = if (wifi) settings.streamQuality else settings.streamQualityMobile
    SettingRow("Automático", subtitle = "Adapta la calidad de YouTube Music a la conexión al iniciar cada canción.",
        icon = OndaraIcons.Check.takeIf { automatic }, onClick = {
            update { if (wifi) it.copy(automaticStreamQuality = true) else it.copy(automaticStreamQualityMobile = true) }
            dismiss()
        })
    SettingsViewModel.QUALITIES.forEach { (quality, label, details) ->
        SettingRow(label, subtitle = details, icon = OndaraIcons.Check.takeIf { !automatic && quality == current }, onClick = {
            update {
                if (wifi) it.copy(streamQuality = quality, automaticStreamQuality = false)
                else it.copy(streamQualityMobile = quality, automaticStreamQualityMobile = false)
            }
            dismiss()
        })
    }
}

internal fun qualityLabel(quality: AudioQuality) = SettingsViewModel.QUALITIES.first { it.quality == quality }.label

internal fun LazyListScope.section(title: String, query: String = "") {
    if (query.isNotBlank()) return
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

/**
 * Fila de ajuste que se oculta si [query] no coincide con su título, descripción o palabras clave. La comparación
 * ignora mayúsculas y tildes. O(l) por fila.
 */
internal fun LazyListScope.setting(key: String, query: String, words: String, content: @Composable () -> Unit) {
    if (query.isNotBlank() && !normalizeSearch(words).contains(normalizeSearch(query.trim()))) return
    item(key = key, contentType = "setting") { content() }
}

private fun normalizeSearch(text: String): String =
    java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

/**
 * Personalización (v9): fuentes del perfil musical, aprendizaje del historial y nivel de descubrimiento. Los gustos son
 * independientes del tema visual. Todo se calcula en el dispositivo.
 */
private fun LazyListScope.personalizationSection(
    query: String,
    prefs: PersonalizationSettings,
    accounts: AccountsState,
    update: ((PersonalizationSettings) -> PersonalizationSettings) -> Unit,
    onRefresh: () -> Unit,
    onReset: () -> Unit,
) {
    section("Personalización", query)
    setting("taste-history", query, "taste-history Aprender de lo que escucho Usa el historial de este dispositivo para Inicio, mixes y Ondara Flow") {
        SettingRow(
            "Aprender de lo que escucho", subtitle = "Usa el historial de este dispositivo para Inicio, mixes y Ondara Flow",
            icon = OndaraIcons.Wave,
        ) { OndaraSwitch(prefs.learnFromHistory, { v -> update { it.copy(learnFromHistory = v) } }) }
    }
    setting("taste-youtube", query, "Usar mi biblioteca de YouTube Music personalización") {
        SettingRow(
            "Usar mi biblioteca de YouTube Music",
            subtitle = if (accounts.youtube.isEmpty()) "Sin cuenta conectada" else "Me gusta, playlists y suscripciones importadas",
            icon = OndaraIcons.Library,
        ) { OndaraSwitch(prefs.useYouTubeLibrary, { v -> update { it.copy(useYouTubeLibrary = v) } }) }
    }
    setting("taste-spotify", query, "Usar mi biblioteca de Spotify personalización") {
        SettingRow(
            "Usar mi biblioteca de Spotify",
            subtitle = if (accounts.spotify == null) "Sin cuenta conectada" else "Canciones guardadas, playlists y artistas seguidos importados",
            icon = OndaraIcons.Spotify,
        ) { OndaraSwitch(prefs.useSpotifyLibrary, { v -> update { it.copy(useSpotifyLibrary = v) } }) }
    }
    setting("taste-discovery", query, "taste-discovery Nivel de descubrimiento Cuánta música nueva mezclan las recomendaciones") {
        Column(Modifier.padding(vertical = OndaraTheme.spacing.xs)) {
            SettingRow("Nivel de descubrimiento", subtitle = "Cuánta música nueva mezclan las recomendaciones", icon = OndaraIcons.Bolt)
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = OndaraTheme.spacing.screen),
                horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm),
            ) {
                listOf(
                    PersonalizationSettings.DISCOVERY_LOW to "Lo conocido",
                    PersonalizationSettings.DISCOVERY_BALANCED to "Equilibrado",
                    PersonalizationSettings.DISCOVERY_HIGH to "Mucho nuevo",
                ).forEach { (level, label) ->
                    OndaraChip(label, prefs.discovery == level, { update { it.copy(discovery = level) } })
                }
            }
        }
    }
    setting("taste-refresh", query, "taste-refresh Actualizar recomendaciones Recalcula Inicio y los mixes ahora") {
        SettingRow("Actualizar recomendaciones", subtitle = "Recalcula Inicio y los mixes ahora", icon = OndaraIcons.Wave, onClick = onRefresh)
    }
    setting("taste-reset", query, "taste-reset Restablecer perfil musical Empieza de cero sin borrar historial ni biblioteca") {
        SettingRow(
            "Restablecer perfil musical", subtitle = "Empieza de cero sin borrar historial ni biblioteca",
            icon = OndaraIcons.Info, onClick = onReset,
        )
    }
}
