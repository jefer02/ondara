# PROGRESS v6 — modo ligero inteligente, Lossless, música local, DAC USB e insignias

Rama: `feat/v6-ligero-audio-local` (desde `main` = acdede7, que ya contiene el modo ligero de v5: ab959d6).
Briefs y presupuesto: `.codex-tasks/v6-*.md`, `.codex-tasks/presupuesto.md` (ignorados por git). Progreso v5: `docs/PROGRESS-v5.md`.
Codex se lanza con el orquestador T3 (`delegate_task`, worktree aislado, máx. 2 a la vez); Gradle solo lo ejecuta Claude.

## Modo ligero existente (análisis 1.4, v5)
- **Qué desactiva**: `OndaraTheme(lite=true)` → `materials.blur = 0` (vidrio Haze y desenfoque progresivo en mate),
  `blurEffects=false` (los `Modifier.blur` grandes pasan a `SoftBlurArtwork`), sin vídeo de fondo en Cine, mesh quieto,
  sin grano, skeletons estáticos, transición de tema por fundido, portadas ≤ 720 px, progreso del mini-reproductor a 4 Hz,
  modo vídeo topado a 480p; además `reduceMotion = true`.
- **Automático**: `DevicePerformance.isLowEnd` una vez por proceso, solo hardware (low RAM, ≤ 4 GB, ≤ 4 núcleos,
  solo núcleos de eficiencia, < 2,1 GHz, Android ≤ 9). No mide tirones reales.
- **Preferencia**: `UserSettings.performanceMode` = AUTO / LITE / FULL (Ajustes → Apariencia, chips).
- **Reproductor**: `FullPlayer` apaga el canvas (`canvasEnabled`), `CanvasBackground` no crea las ranuras de vídeo,
  `PlayerHost` baja el refresco del progreso y `PlayerViewModel` topa el modo vídeo a 480p. El audio no cambia.
- **Vídeo/carátulas animadas**: canvas con 2 ExoPlayer en ranuras alternas (crossfade del bucle) + otro para el modo
  vídeo, sobre `TextureView`. En lite se elimina por completo.

## Olas
| Ola | Tarea | Responsable | Estado |
|---|---|---|---|
| 0 | interfaces compartidas | Claude | hecha (1ec1d9c) |
| 1 | ligero-auto | Codex (gpt-6.2-astra/high) | hecha (f9816d5) |
| 1 | local-biblioteca | Codex (parcial, sin cuota) + Claude | hecha (ver commit feat(local)) |
| 3* | insignia-calidad | Claude (adelantada: solo dependía de `badgeFor`) | hecha (bf09853) |
| 3* | servidor-lossless (núcleo) | Claude | proveedores 6ad6754, verificación en vivo 4a8fb6e, repositorio 323d813, reproducción 8e0180b, ajustes 5c0dab4 |
| 2 | ligero-video, usb-dac | Codex | briefs listos; tras integrar la ola 1 |
| 4 | usb-driver-propio | — | pendiente |

## Hecho
- Interfaces: `PerformanceTier/PerformanceGovernor`, `AudioQualityInfo` (sustituye a `StreamInfo`, con alias),
  `AudioOutputRoute/AudioRouteMonitor`, `badgeFor`, `MusicProvider/ProviderRegistry/StreamCandidate/pickCandidate`.
- Insignia propia bajo la barra de progreso en todos los layouts + hoja "Información de audio".
- `:source:servers`: Subsonic/OpenSubsonic (Navidrome, Gonic, Airsonic, Ampache), Jellyfin y extensiones HTTP
  (protocolo compatible con Echo Music; sin ejecutar código). **Verificado en vivo** contra Navidrome 0.64.2:
  Lossless = FLAC 24/96 byte a byte (`docs/verificacion/v6/servidor-lossless-navidrome.md`).
- Credenciales de servidores cifradas (SecretStore/Keystore); `AudioQuality.LOSSLESS`; reproducción y descargas `srv.*`.
- Modo ligero automático: gobernador JankStats FULL/LIGHT/MINIMAL, histéresis entre sesiones, overlay de depuración.
- Biblioteca del dispositivo: MediaStore incremental + carpetas SAF, Room v5, STREAMINFO FLAC exacto, LRC,
  ReplayGain, pantalla «En este dispositivo» (canciones/álbumes/artistas/carpetas), sink de alta resolución.
- `ProviderRegistryImpl` une local + servidores; la búsqueda consulta todos en paralelo (4 s, 8 resultados).
- Toda la base pasa `detekt` (corregidos avisos previos en servidores, insignia y parser UAC).

## Pendiente de servidor-lossless
- Navegación por álbumes/artistas/playlists remotos en Biblioteca.
- Qobuz/Deezer: **no integrados**. Requieren APIs/credenciales de socio que el proyecto no tiene; no se usan
  endpoints no autorizados. Ver la sección de limitaciones en AGENT.md (decisión 73).

## Pendiente de local-biblioteca
- APE, WavPack y DSF/DFF se indexan pero Media3 no tiene extractor: no se reproducen (AGENT.md decisión 74).
- Medidor del tema Neón ciego en la ruta de alta resolución.

## Siguiente paso exacto
Ola 2: ligero-video y usb-dac (briefs en `.codex-tasks/`).
