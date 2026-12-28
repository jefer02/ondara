package app.ondara.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Preferencias del usuario. Se persisten con DataStore tipado codificado en Protocol Buffers
 * (kotlinx.serialization-protobuf), por eso todos los campos tienen valor por defecto.
 */
@Serializable
data class UserSettings(
    val themeId: String = "ondara",
    /** Calidad de streaming en redes sin medición, normalmente Wi-Fi. */
    val streamQuality: AudioQuality = AudioQuality.HIGH,
    val downloadQuality: AudioQuality = AudioQuality.HIGH,
    /** Transiciones activas por defecto en modo Automático (ver [transitionStyle]). */
    val crossfadeSeconds: Int = 5,
    val normalizeVolume: Boolean = true,
    val skipSilence: Boolean = false,
    val equalizer: EqualizerSettings = EqualizerSettings(),
    /** Radio infinita: al acabarse la cola se añaden canciones relacionadas. */
    val ondaraFlow: Boolean = true,
    val crashReports: Boolean = false,
    val haptics: Boolean = true,
    /** URL base de un servidor de extensión de audio (vacío = desactivado). */
    val extensionEndpoint: String = "",
    /** Cookie de music.youtube.com si el usuario inició sesión (opcional). */
    val youtubeCookie: String = "",
    val contentLanguage: String = "es",
    val contentCountry: String = "CO",
    // --- v2: los campos nuevos se añaden SIEMPRE al final (el número de campo protobuf es posicional). ---
    val profileName: String = "",
    /** Ruta absoluta de la foto de perfil copiada a `files/`, o vacío para el avatar de iniciales. */
    val avatarPath: String = "",
    /** Primer arranque (epoch ms); el perfil lo muestra como "Escuchando desde". */
    val joinedAtMs: Long = 0,
    val onboardingDone: Boolean = false,
    val accountsBannerDismissed: Boolean = false,
    /** Client ID de la app que el usuario creó en Spotify for Developers (modo oficial, PKCE). */
    val spotifyClientId: String = "",
    /** Modo experimental de Spotify (cookie `sp_dc`); desactivado por defecto. */
    val spotifyExperimental: Boolean = false,
    /** Dar "Me gusta" en Ondara lo marca también en YouTube Music. */
    val syncLikes: Boolean = false,
    val translateLyrics: Boolean = true,
    /** Portadas tramadas a dos tonos en los temas que lo soportan (Tinta). */
    val ditherArtwork: Boolean = true,
    val lastSpotifySyncMs: Long = 0,
    /** Campo global antiguo, reservado para migrar ajustes y backups existentes. */
    @SerialName("playerLayout")
    val legacyPlayerLayout: String = PLAYER_LAYOUT_THEME,
    /** Vídeo de fondo en el layout Cine. */
    val videoBackground: Boolean = true,
    val videoWifiOnly: Boolean = true,
    /** Tema Tinta: tramado de dos tonos también sobre el vídeo. */
    val ditherVideo: Boolean = true,
    val avatarPixelEffect: Boolean = true,
    val avatarPixelBlocks: Int = 48,
    val avatarRevision: Long = 0,
    /** Calidad de streaming en redes medidas, normalmente datos móviles. */
    val streamQualityMobile: AudioQuality = AudioQuality.NORMAL,
    /** Letra sincronizada (línea actual) dentro del reproductor, en todos los diseños. Desactivada por defecto. */
    val playerLyrics: Boolean = false,
    /** Tope de altura del modo vídeo (0 = automática). */
    val videoQuality: Int = 0,
    /** Apariencia: "THEME" (lo que diga el tema), "SYSTEM", "LIGHT" o "DARK". Solo cambia los temas con paleta clara. */
    val appearance: String = APPEARANCE_THEME,
    /** Modo visual: AUTO adapta el nivel al hardware y los tirones, LITE lo limita y FULL desactiva el ajuste. */
    val performanceMode: String = PERFORMANCE_AUTO,
    val perfLastTier: String = "",
    val perfLastJankPercent: Float = -1f,
    val liteNoticeShown: Boolean = false,
    val perfOverlay: Boolean = false,
    /** v6: ruta bit a bit con DAC USB (Android 14+, `setPreferredMixerAttributes`). Apaga EQ, normalización, etc. */
    val usbBitPerfect: Boolean = false,
    /** Layout elegido por id de tema. Sin entrada se usa el layout definido por el tema. */
    val playerLayoutByTheme: Map<String, String> = emptyMap(),
    val usbDirect: Boolean = false,
    // --- v8 (Mochy): perfil con tarjeta de identidad, onboarding nuevo y tutorial. ---
    /** Número de la tarjeta de identidad ("PERFIL USR#<n>"); 0 = aún sin asignar (se genera al crear el perfil). */
    val profileTag: Long = 0,
    /** Versión del onboarding completada: 0 = ninguno, 1 = el de v2–v7, [ONBOARDING_V8] = el de Mochy. */
    val onboardingVersion: Int = 0,
    /** El usuario terminó u omitió el tutorial interactivo del reproductor. */
    val tutorialDone: Boolean = false,
    /** "Desactivar desenfoque" (aviso de rendimiento del onboarding o Ajustes): sin blur en ningún nivel. */
    val blurDisabled: Boolean = false,
    /** Resultado de la medición del onboarding: % de fotogramas lentos con blur (−1 = sin medir). */
    val blurProbeJankPercent: Float = -1f,
    /** Descargas solo con Wi‑Fi (redes no medidas). */
    val downloadsWifiOnly: Boolean = false,
    /** El usuario cambió a mano «Clip de fondo»: en MINIMAL solo se reproduce el vídeo si lo activó él. */
    val videoBackgroundExplicit: Boolean = false,
    val audioProviderOrder: List<String> = emptyList(),
    val transitionStyle: String = "auto",
    val audioLab: AudioLabSettings = AudioLabSettings(),
    // Campos 55 y 56 reservados para leer preferencias y copias anteriores.
    @SerialName("autoMix")
    private val legacyAutoMix: Boolean = false,
    @SerialName("autoMixGenres")
    private val legacyAutoMixGenres: List<String> = emptyList(),
    val importBannerDismissed: Boolean = false,
    val soundMixer: SoundMixerSettings = SoundMixerSettings(),
    val automaticGaplessAlbums: Boolean = true,
    val soundMixerDefaultMigrated: Boolean = false,
    /** Las transiciones automáticas ya se activaron una vez en una instalación existente. */
    val transitionDefaultMigrated: Boolean = false,
    // --- v9 (descargas offline): al final por el número de campo posicional del protobuf. ---
    /** Tope de canciones descargadas; 0 = sin límite. 10.000 imita el límite de Spotify. */
    val downloadLimitSongs: Int = 10_000,
    /** Tope de almacenamiento en GB; 0 = sin límite. */
    val downloadLimitGb: Int = 0,
    /** Reproducir y navegar solo lo descargado; no se toca la red. */
    val offlineMode: Boolean = false,
    /** Al marcar una canción como favorita se descarga sola (WorkManager respeta «solo Wi-Fi»). */
    val autoDownloadFavorites: Boolean = false,
    // --- v10 ("Tus me gusta") ---
    /** «Tus me gusta» oculta de Fijados; al desfijarla no se borra ni desaparece del resto de la app. */
    val likesPinHidden: Boolean = false,
    /** Descarga automática al dar corazón; activa por defecto y con interruptor en la playlist. */
    val autoDownloadLikes: Boolean = true,
    /** Momento en que se fijó «Tus me gusta» por última vez; 0 = fijada por defecto, detrás de las playlists fijadas. */
    val likesPinnedAt: Long = 0,
    // --- v9 (personalización) ---
    /** Fuentes del perfil musical, aprendizaje del historial y nivel de descubrimiento. */
    val personalization: PersonalizationSettings = PersonalizationSettings(),
    /** Selección automática de streaming de catálogo. Los valores fijos se conservan para servidores y rutas limpias. */
    val automaticStreamQuality: Boolean = false,
    val automaticStreamQualityMobile: Boolean = false,
    // --- Ondara TV ---
    /** Calidad visual de la app de TV: "AUTO", "HIGH", "MEDIUM" o "LOW" (`TvVisualMode`). El teléfono no lo usa. */
    val tvVisualMode: String = "AUTO",
    /** TV: el vídeo oficial de la canción de fondo en «Reproduciendo» (si no hay, la portada desenfocada). */
    val tvBackgroundVideo: Boolean = true,
    /** TV: panel de letra sincronizada en «Reproduciendo». */
    val tvLyrics: Boolean = true,
) {
    companion object {
        const val APPEARANCE_THEME = "THEME"
        const val PLAYER_LAYOUT_THEME = "THEME"
        const val PERFORMANCE_AUTO = "AUTO"

        /** Versión del onboarding de Mochy (v8). Quien tenga `onboardingDone` y una versión menor ve la versión corta. */
        const val ONBOARDING_V8 = 2
    }
}

/** Mantiene el orden guardado, descarta fuentes retiradas y añade las recién configuradas al final. */
fun UserSettings.orderedProviders(available: List<String>): List<String> =
    (audioProviderOrder.filter { it in available } + available).distinct()
