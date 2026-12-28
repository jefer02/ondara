# AGENT.md — Ondara

Guía para quien (persona o agente) trabaje en este repositorio: arquitectura, convenciones y las
decisiones que se tomaron al construirlo.

## Cómo compilar

```bash
./gradlew :app:assembleDebug          # APK en app/build/outputs/apk/debug/
./gradlew test testDebugUnitTest      # tests JVM + Robolectric
./gradlew :core:designsystem:recordRoborazziDebug   # screenshots por tema
./gradlew :feature:home:recordRoborazziDebug --max-workers=1   # idem por pantalla (home, search, library, artist, account, lyrics, player)
./gradlew detekt :app:lintDebug
ONDARA_LIVE=1 ./gradlew :source:resolver:test --tests '*Live*'   # contra YouTube real
./gradlew :tv:assembleDebug :tv:lintDebug                            # Ondara TV (app.ondara.tv)
./gradlew :core:tvui:testDebugUnitTest :tv:recordRoborazziDebug --max-workers=1   # foco + capturas 1920×1080 por nivel
bash tv/check-native.sh tv/build/outputs/apk/release/tv-release.apk  # ABIs 32/64 bits y alineación de 16 KB
```

Requiere JDK 21 (`gradle/gradle-daemon-jvm.properties` lo fija) y Android SDK con `platforms;android-37.0`.
En máquinas con poca RAM: `gradle.properties` ya limita el daemon a 2 GB y el de Kotlin a 1 GB. Con 9–10 GB,
los tests de Robolectric deben ir con `--max-workers=1` (cada JVM de test reserva hasta 1,5 GB más memoria nativa).

## Módulos

```
:app                 Activity, grafo de navegación, raíz de tema, DI de arranque
:core:model          modelos de dominio puros (JVM)
:core:domain         interfaces de repositorio, PlayerController, casos de uso (JVM)
:core:network        Ktor (motor OkHttp) + helpers de JSON tolerante (JVM)
:core:database       Room
:core:datastore      DataStore tipado (protobuf vía kotlinx.serialization)
:core:data           repositorios offline-first, importación, backup, módulo Hilt de red
:core:designsystem   tokens, ThemeSpec, 8 temas JSON (incl. Tinta y Spotify), componentes propios, shaders, ImmersiveHeroScaffold
:core:ui             componentes compuestos (SongRow, Shelf, DetailScaffold, menú de canción), base MVI, Nav
:source:innertube    cliente + parser de InnerTube (JVM)
:source:resolver     StreamResolver + estrategias + caché LRU/TTL (JVM)
:source:lyrics       proveedores, parsers LRC/KRC, agregador con scoring (JVM)
:source:spotify      SpotifyAuthProvider (PKCE oficial / cookie experimental), cliente, TrackMatcher (JVM)
:source:canvas       cadena de proveedores de canvas (Apple Music → Tidal), caché LRU + JSON y cálculo del clip (JVM)
:playback            ExoPlayer, MediaLibraryService, crossfade, descargas, widget, canvas en bucle (Cine)
:feature:*           home, news, radio, search, library, player, album, artist, playlist, lyrics, settings, themes, account
:benchmark           Macrobenchmark + generador de Baseline Profile
:tv                  Ondara TV (app.ondara.tv): Android TV, Google TV y Fire TV. No depende de :app
:core:tvui           componentes de TV sobre :core:designsystem: foco, barra lateral, filas, tarjetas, diálogos
build-logic/         convention plugins (ondara.jvm.library, ondara.android.library/compose/feature/application, ondara.hilt)
```

Regla de dependencias: `feature → domain ← data → source`. **Ningún feature depende de otro**: se
comunican emitiendo `Nav` (en `:core:ui`) que `:app` traduce a rutas, y `:app` inyecta la vista de
letra de `:feature:lyrics` en `:feature:player` como *slot*. `:playback` implementa
`PlayerController` y `DownloadRepository`; los features solo ven las interfaces.

## Convenciones

- **MVI** por pantalla: `XUiState` (data class inmutable), `XEvent` (sealed), `XEffect` (one-shot),
  sobre `MviViewModel` (`:core:ui`). La UI solo llama a `onEvent`.
- **Offline-first**: `CatalogRepositoryImpl.cached()` emite Room → red → Room. `Resource<T>` modela carga/éxito/error.
- **Sin Material 3**: no es dependencia. Todo componente visible vive en `:core:designsystem`.
  Nada de valores sueltos: colores, tipos, formas, movimiento y materiales salen de `OndaraTheme.*`.
- **Sin spinners**: los estados de carga usan `Skeleton`.
- **Animaciones**: springs de `OndaraTheme.motion`; lo que cambia por frame se lee en la fase de
  dibujo (`graphicsLayer {}`, `drawBehind {}`) para no recomponer. Respetar `motion.reduced`.
- **Accesibilidad**: todo `OndaraIconButton` exige `contentDescription`; objetivos táctiles ≥ 48 dp;
  las paletas se validan contra WCAG AA en `ThemeSpecTest`.
- **Big O**: cada algoritmo no trivial documenta su complejidad en el KDoc (ver tabla abajo).
- Commits: Conventional Commits. Comentarios y textos de UI en español.
- Tests: JUnit 5 en todos los módulos; el motor *vintage* ejecuta los JUnit 4 de Robolectric/Roborazzi.

## Tema Spotify (visual congelado)

- **Paridad funcional**: toda función, arreglo o pantalla nueva debe funcionar con el tema Spotify
  activo. No vale dejarlo "solo para los otros temas".
- **Aspecto congelado**: no se rediseña. Colores, tipografía, formas, espaciados, cabeceras, filas,
  botones y mini-reproductor se quedan como están; los rediseños de otros temas no se portan.
- Al fusionar ramas: se acepta la lógica nueva (`core/domain`, `core/data`, `source/*`) y se conserva
  la rama `OndaraTheme.spotifyChrome` de Inicio y Biblioteca tal cual, añadiendo dentro solo los
  enganches nuevos.
- Detalle, archivos y checklist: [docs/TEMA-SPOTIFY.md](docs/TEMA-SPOTIFY.md).
  `SpotifyThemeFrozenTest` y `.github/CODEOWNERS` protegen el tema.

## Algoritmos y su complejidad

| Algoritmo | Dónde | Complejidad |
|---|---|---|
| Shuffle Fisher–Yates con actual en 0 | `core/domain/QueueShuffler.kt` | O(n) tiempo, O(1) extra |
| Línea activa de la letra (búsqueda binaria) | `core/model/Lyrics.kt` | O(log n) por frame |
| Caché de streams LRU + TTL | `source/resolver/StreamResolver.kt` | O(1) get/put |
| Cadena de estrategias | `StreamResolver.resolve` | O(k) peor caso, O(1) con caché |
| Scoring de letras + Jaro–Winkler | `source/lyrics/LyricsAggregator.kt` | O(p·m); tiempo de pared = max de latencias |
| Parser LRC / KRC | `source/lyrics/Parsers.kt` | O(n log n) / O(n) |
| Debounce de búsqueda | `feature/search` | `debounce(300).distinctUntilChanged()` |
| Pre-resolución i+1 | `playback/PlayerControllerImpl.prefetchNext` | salto: de O(red) a acierto O(1) |
| Contraste AA (búsqueda binaria de mezcla) | `designsystem/theme/ColorMath.kt` | O(log 1/ε) |
| CSV RFC 4180 | `core/domain/UseCases.kt` | O(n) |
| `TrackMatcher` (0.45·título + 0.30·artista + 0.25·duración, Jaro–Winkler) | `source/spotify/TrackMatcher.kt` | O(k·L²) por pista (k candidatos, L longitud); n pistas con `Semaphore(4)` |
| Ranking de Top Picks / mixes (`rankBy`) | `core/data/PersonalRepositoryImpl.kt` | O(n log n) |
| Estado de ánimo por géneros (MusicBrainz, caché Room) | `PersonalRepositoryImpl.MoodClassifier` | O(a·t), a artistas, t etiquetas |
| Traducción de letras por lotes de 1 400 caracteres | `core/data/LyricsTranslator.kt` | O(n), ⌈chars/1400⌉ peticiones |
| Agrupación de resultados de búsqueda (resultado principal = canción; vídeos al final) | `feature/search/SearchResults.kt` | O(n) |
| Equivalencia vídeo → canción (título normalizado + artista + duración ±9 s) | `core/domain/SongEquivalence.kt` | O(n + l) construcción, O(l) por consulta |
| Canción equivalente en la primera página de "Todo" | `core/data/CatalogRepositoryImpl.preferSong` | O(n + m + l), ≤ 1 petición extra |
| Cadena de canvas Apple Music → Tidal → clip de YouTube | `source/canvas/CanvasChain.kt` | O(p) proveedores; acierto de caché O(1) (LRU 64 + JSON) |
| Clip de 7 s (estribillo = línea más repetida, o centro) | `source/canvas/CanvasChain.canvasClip` | O(n + c) |
| Stream de vídeo del canvas (1080p → 720p → >1080p → SD) | `source/resolver/Video.kt` `pickBackground` | O(n) tiempo, O(1) espacio |
| Portada de mix (pila de carátulas rasterizada, LRU 16 MiB) | `core/ui/MixCover.kt` | O(p) píxeles al generar, O(1) en acierto |
| Subtítulo de mix ("N canciones · A, B, C…") | `core/model/MixPresentation.kt` | O(n + a log a) |
| Etiqueta de pestaña con *auto-size* por pasos | `designsystem/component/Layout.kt` `NavigationLabel` | O(k·l), solo al cambiar ancho o texto |
| Línea de letra en caja fija (búsqueda binaria del tamaño, 8 pasos) | `feature/lyrics/Lyrics.kt` `CurrentLyricLineContent` | O(8·n) por línea nueva |
| Dithering Bayer 4×4 (AGSL) | `designsystem/component/Effects.kt` | O(1) por píxel |
| Colapso del título grande / barra inferior (NestedScroll) | `designsystem/component/Layout.kt` | O(1) por evento de scroll |
| Carrera de estrategias de stream (gana la de mayor prioridad dentro de 800 ms) | `source/resolver/StreamResolver.kt` | O(k) peticiones en paralelo; tiempo de pared ≈ la más rápida válida |
| Mejor stream por itag (preferencia por calidad y red) | `source/resolver` `pickAudio` | O(n) formatos |
| Biquads RBJ (TDF-II, doble precisión) + rampa de coeficientes 50 ms en bloques de 16 | `core/domain/audio/Biquad.kt`, `EffectsEngine.kt` | O(b) por muestra y canal; O(b) por bloque al interpolar |
| Limitador look-ahead 1,5 ms (deque monótona) + soft-clip tanh | `core/domain/audio/Spatial.kt` `SoftLimiter` | O(1) amortizado por muestra, O(L) memoria |
| Crossfeed BS2B, amplitud M/S, Ondara Spatial (reflexiones en taps no conmensurables) | `core/domain/audio/Spatial.kt` | O(1) por muestra |
| Respuesta en frecuencia de la curva (UI) | `EqCurve.responseDb` | O(f·b): 96 frecuencias × ≤16 bandas |
| Preamplificación automática (pico de la curva) | `EqCurve.autoPreampDb` | O(f·b) |
| Búsqueda en el índice de AutoEq | `core/domain/audio/AutoEq.kt` | O(n) sobre ~4 000 entradas; índice en caché 7 días |
| Normalización de consultas (minúsculas, sin tildes, espacios colapsados) | `core/domain/SearchQuery.kt` | O(l) |
| Caché LRU de sugerencias en vivo / vídeos encontrados | `core/domain/SearchQuery.kt` `LruMap` | O(1) get/put |
| Máquina de estados del modo vídeo | `core/domain/VideoMode.kt` `VideoModeMachine` | O(1) por evento |
| Corrección de deriva vídeo/audio (velocidad 0,98–1,02×, seek > 1,5 s) | `core/domain/VideoMode.kt` `DriftCorrector` | O(1) cada 500 ms |
| Reglas de "deslizar = a continuación" (umbral 30 %, deshacer, mover en la cola) | `core/domain/SwipeQueue.kt` | O(1) |
| Geometría de la gráfica del EQ (eje log, punto más cercano) | `feature/settings/EqGeometry.kt` | O(1); O(b) para el punto más cercano |
| Desenfoque progresivo inferior (RenderEffect con máscara en degradado) | `designsystem/component/ProgressiveBlur.kt` | O(p) en GPU por fotograma; sin coste en CPU |

## Decisiones

1. **Carpeta del proyecto**: se construyó en `~/ondara` porque el directorio de trabajo era el home (no vacío).
2. **Toolchain sin sudo**: JDK 21 (Temurin), Gradle y Android SDK instalados en `~/Android/`. El sistema solo tenía JDK 27, que AGP no soporta.
3. **Versiones** (verificadas en Maven el 2026-11-15): AGP 9.5.1, Kotlin 2.4.21, KSP 2.3.14, Gradle 9.9.1, Compose BOM 2026.09.00, Media3 1.11.1, Hilt 2.60.1, Room 2.8.5, Ktor 3.6.1. `compileSdk = 37` (lo exigen dependencias recientes), `targetSdk = 36`, `minSdk = 26`.
4. **AGP 9 con Kotlin integrado**: no se aplica `org.jetbrains.kotlin.android`; los convention plugins configuran `KotlinCompile` directamente.
5. **Proto DataStore sin plugin de protobuf**: `DataStore<UserSettings>` con un `Serializer` que codifica en Protocol Buffers mediante `kotlinx-serialization-protobuf`. Mismo formato binario, sin generación de código ni el plugin de Gradle (compatibilidad incierta con AGP 9).
6. **Sin Material 3 como dependencia**: el prompt lo permitía "como base técnica"; se prescindió por completo (texto sobre `BasicText`, interacción con spring en vez de ripple, hojas y diálogos propios). Así es imposible que quede un componente M3 sin personalizar.
7. **Blur de vidrio con Haze 1.7.3**: la 2.x cambió toda la API; se fijó la última 1.x. Dentro de la fuente de haze (las pantallas) las barras usan tinte translúcido; la navegación y el mini-reproductor (hermanos de la fuente) sí desenfocan de verdad.
8. **Tipografías**: Clash Display / General Sans no son redistribuibles en un repo GPL. Se usan fuentes variables OFL: Space Grotesk (display), Inter (UI), JetBrains Mono (tiempos), Doto (matriz de puntos, tema Mono), Fraunces (Vinilo), Unbounded (Neón).
9. **Iconos propios** (`OndaraIcons`): set de trazo dibujado a mano con `ImageVector.Builder`; no se depende de material-icons.
10. **Resolución de streams**: orden `ExtensionStrategy` (solo si el usuario configura un servidor) → `NewPipeStrategy` → `InnerTubeClientStrategy` (rota ANDROID → IOS → ANDROID_VR). Verificado en vivo: NewPipe e InnerTube (ANDROID/IOS) devuelven URLs reproducibles; ANDROID_VR pide inicio de sesión desde esta red, por eso va al final. No se implementó generación propia de PoToken: NewPipeExtractor ya cubre el descifrado de firma.
11. **403**: `onPlayerError` invalida la caché y llama a `resolveAfterFailure`, que salta la estrategia que falló; un solo reintento por canción conservando la posición.
12. **Crossfade real con dos ExoPlayer**: «Automático» abre la próxima pista a volumen cero cinco segundos antes del final. El reproductor entrante toma la sesión y marca las rampas de igual potencia (seno y coseno). El fundido manual usa PCM solapado en un solo sink. Con el fundido desactivado se usa el gapless nativo de ExoPlayer.
13. **Normalización**: `volume = 10^(−loudnessDb/20)` solo cuando `loudnessDb > 0` (atenuar, nunca amplificar). La loudness viene de InnerTube; NewPipe no la expone, así que con NewPipe no hay ajuste.
14. **Amplitud para el tema Neón**: `TeeAudioProcessor` mide el RMS del PCM propio; no se pide permiso de micrófono (se descartó `Visualizer`).
15. **Shuffle físico**: al activar se reordena la cola del reproductor (actual en 0) y se guarda el orden original para restaurarlo; la cola visible siempre es el orden real.
16. **Descargas**: WorkManager escribe rangos HTTP en la `SimpleCache` permanente de Media3, con clave igual al id de canción. Cada intento resuelve una URL fresca. La descarga guarda el formato y la longitud esperada, conserva los fragmentos compatibles y publica la longitud de reproducción tras comprobar todos los bytes. Una descarga completa se reproduce con una fuente exclusivamente local. La precarga de streaming sigue usando `CacheWriter`.
17. **Widget con RemoteViews** (no Glance): menos dependencias para un widget de una fila.
18. **Letras**: KuGou (KRC, palabra a palabra), LRCLIB (por línea) y la pestaña de letra de YouTube Music (texto plano) vía `PlainTextProvider`. **SimpMusic Lyrics no se integró**: su API responde 403 "only available to SimpMusic clients". BetterLyrics exige API key y YouLyPlus devolvía error; quedan fuera.
19. **Inicio de sesión opcional**: WebView a la página oficial de Google; se guarda solo la cookie de `music.youtube.com` en DataStore y se excluye de los backups.
20. **Informes de fallos**: ACRA solo se inicializa si el usuario lo activa; el *sender* es local (JSON en `files/crash`). Sin Firebase ni red.
21. **Backup**: JSON; con contraseña → PBKDF2-HMAC-SHA256 (120 000 iteraciones) + AES-256-GCM.
22. **Detekt 1.23.8 + detekt-formatting** hace de linter y de ktlint (un solo plugin).
23. **Transición de tema**: `ThemeTransitionHost` graba la pantalla en un `GraphicsLayer`, espera a que el tema nuevo esté compuesto y lo descubre con un círculo desde el toque.

24. **R8 desactivado en release**: sin dispositivo no se pudieron validar las reglas *keep* (NewPipe/Rhino, Ktor). `proguard-rules.pro` trae un punto de partida.
25. **Prueba de humo sobre Robolectric** (`app/src/test/.../AppSmokeTest.kt`): arranca la `MainActivity` real con el grafo Hilt de producción, recorre Inicio → Buscar → Biblioteca → Ajustes → Temas y aplica los 6 temas. Corre sin red (proxy inexistente) y precalienta la caché JNI de `java.nio` del runtime nativo de Robolectric, que aborta si el primer uso ocurre en un hilo de fondo.
26. **Lint**: 0 errores; queda 1 aviso conocido (Haze 2.x disponible, ver decisión 7).
27. **Límites y modo sin conexión (v9)**: el gestor respeta un tope configurable de canciones (10.000 por defecto, como Spotify) y de almacenamiento en GB; `DownloadLimits` concentra las reglas en `core/domain` para probarlas sin Android. `offlineMode` corta la red en catálogo, canvas, precarga y reproductor, y el Worker deja las pistas en cola hasta desactivarlo. La descarga automática de favoritas se engancha en `LibraryRepositoryImpl.toggleFavorite` y comparte la misma cola de WorkManager.

## Decisiones v2 (rediseño, 2026-11-17)

27. **Ejecución con agentes paralelos**: cada agente tuvo módulos propios (`docs/agentes/REGLAS.md`) y Gradle
    serializado con `flock /tmp/ondara-gradle.lock` (9 GB de RAM). Parte del trabajo se delegó a Codex (OpenAI)
    a petición del usuario; la integración, la compilación y los commits los hizo el agente principal.
28. **Navegación**: píldora de vidrio con 4 pestañas (Inicio, Novedades, Radio, Biblioteca) + círculo de Buscar.
    Al desplazar hacia abajo encoge al icono activo con el mini-reproductor al lado (`ChromeState`, spring 0.8).
    Ajustes y Temas salen de la cabecera y pasan a la hoja de Cuenta (avatar, único botón a la derecha).
29. **Haze por pantalla**: Haze no puede aplicar el efecto dentro de su propia fuente, así que `ScreenScaffold`
    crea un `HazeState` local para el título grande y el *scrim* progresivo de la barra de estado; la
    navegación, el mini-reproductor y la hoja de Cuenta (`GlassOverlaySheet`) son hermanos de la fuente global.
30. **Ondara Flow** se movió de Inicio a Radio. Inicio sigue el orden de Apple Music; "Volver a escuchar" es
    carrusel y se oculta con menos de 3 elementos.
31. **Mixes virtuales** (`MixIds`): Favoritos, Novedades, Calma, Descubrir, Replay y estaciones se calculan al
    abrirlos a partir del historial local; las portadas son *mesh gradients* generados, no imágenes.
32. **Estados de ánimo y géneros**: etiquetas de MusicBrainz por artista (sin clave, 1 petición/s, caché en
    Room `artist_tags`). Sin red, el perfil muestra los datos que haya, nunca valores inventados.
33. **Traducción de letras**: endpoint público `translate_a/single` (cliente `gtx`) de Google, sin clave; se
    guarda con la letra. Desactivable en Ajustes. Si el idioma ya es el del usuario no hay petición.
34. **Credenciales en Keystore**: las cookies de YouTube Music (multi-cuenta) y los tokens de Spotify van en
    `SecretStore` (AES-256-GCM con clave de Android Keystore), no en DataStore. La cookie antigua
    `youtubeCookie` se migra y se borra al arrancar. Cerrar sesión borra cookies del WebView y el secreto.
35. **YouTube Music autenticado**: `SAPISIDHASH` (`SHA-1(ts + " " + SAPISID + " " + origin)`) en InnerTube
    para biblioteca, *likes*, historial y recomendaciones. Los *likes* locales se envían con `like/like`
    (`LikePusher`), desactivable.
36. **Spotify por estrategia** (`SpotifyAuthProvider`): oficial PKCE con Custom Tabs y Client ID del usuario
    (limitación de Spotify: 5 usuarios en modo desarrollo y Premium del propietario) o experimental por cookie
    `sp_dc` (APIs internas, TOTP; desactivado por defecto y con aviso; código adaptado de Echo Music y
    Metrolist, GPL-3.0). Importación cada 12 h con WorkManager o a mano, emparejamiento con
    `TrackMatcher` (acepta ≥ 0.8; el resto va a "Sin coincidencia") y caché `spotifyId → videoId` en Room.
37. **Room v2** con `AutoMigration(1 → 2)` (fijados, guardados, recientes, tablas de Spotify, etiquetas).
    Los campos nuevos de `UserSettings` se añadieron **al final**: el número de campo protobuf es posicional.
38. **Tema Tinta**: los tokens del prompt no daban AA en todos los pares; se ajustaron `onMuted` (#8E93AB),
    `surfaceHigh` (#2B2D3A) y `error` (#FF8A8F). Los bloques del layout Bento fuerzan su texto a AA en
    `ThemeSpec`. Portadas con dithering Bayer 4×4 (AGSL en API 33+, escala de grises antes) que pasan a color
    en 300 ms al reproducir. Iconos dibujados a mano (`HandDrawnIcons`) sustituyen al set por nombre.
39. **Reproductor "Cine"** (`PlayerLayout.CINEMATIC`): valor por defecto en la primera instalación
    (`UserSettings.playerLayout = "CINEMATIC"`); `"THEME"` respeta el layout de cada tema. El vídeo de fondo
    **v3: ya no es el vídeo completo** sino un *canvas* corto en bucle (ver "Decisiones v3"): Apple Music →
    Tidal → clip de 7 s del vídeo de YouTube en 720p/1080p. Se detiene en segundo plano, con la pantalla
    apagada, fuera de Cine y con movimiento reducido. En Tinta el canvas puede verse con dithering.
40. **Perfil bento**: paleta extraída con `androidx.palette`; cara dibujada según el ánimo dominante; compartir
    genera un PNG y lo comparte por `FileProvider` (`${applicationId}.share`).
41. **Screenshots por pantalla**: cada feature visible (Inicio, Buscar, Biblioteca, Artista, Perfil, Letras,
    Cine) expone un `XContent(state, onEvent)` sin estado que `XScreen` envuelve con su ViewModel; los tests
    Roborazzi lo pintan con datos de ejemplo (solo en `src/test`) en los 7 temas. En la captura de Cine el
    tramado de vídeo va desactivado: en Robolectric el `RenderEffect` AGSL del fondo se extiende a las capas
    hermanas (texto y controles); en código el fondo y la interfaz son capas separadas, pero falta verificarlo
    en un dispositivo.

## Decisiones v3 (correcciones de REF 6)

Dirección: Claude Code diagnosticó, escribió los *briefs* (`.codex-tasks/*.md`), revisó cada diff, compiló y
probó; **Codex CLI** escribió el grueso del código en *worktrees* aislados (`codex/<tarea>`), de dos en dos y sin
ejecutar Gradle. Cada entrega se revisó entera, se compiló, se integró con `merge --no-ff` y se borró su worktree.

42. **Crasheo al buscar (P1)** — *Codex `search`*. Causa probable (sin stacktrace ni dispositivo): la lambda
    `key` del `LazyColumn` y el contenido leían de Paging por índice (`peek`/`get`) con índices de **otro**
    snapshot; al cerrar el teclado o al cambiar de filtro la `PagingData` encoge entre medida y composición →
    `IndexOutOfBoundsException`. Ahora un único snapshot inmutable alimenta filas, claves y contenido; el acceso
    a Paging (para pedir más páginas) va en `LaunchedEffect` con rango comprobado; claves `tipo_id_índice` únicas
    también en sugerencias e historial; `listItem` del parser tolera renderers incompletos. Regresión:
    `SearchPagingRegressionTest` (Robolectric, lista que encoge + ids repetidos), Unicode/emoji en
    `SearchViewModelTest`, fixture `search_incomplete.json`.
    *Claude*: restauró la deduplicación entre páginas que Codex había quitado de `SearchPagingSource` (sin ella
    volvían las claves repetidas) y ajustó `SearchPagingSourceTest` y `SearchViewModelTest` a las firmas reales.
43. **Canción antes que vídeo (P8)** — *Codex `search`*. `Song.videoType` (`MusicVideoType`, último campo,
    compatible con el JSON cacheado) se lee de `watchEndpointMusicConfig.musicVideoType` (ATV → canción,
    OMV/UGC → vídeo). En "Todo" el resultado principal es la canción equivalente (índice O(n)); si no está, una
    sola petición extra con el filtro Canciones en la primera página. Secciones: principal → Canciones →
    Álbumes → Artistas → Playlists → Vídeos. Tocar un vídeo reproduce su canción equivalente si existe.
44. **Canvas en bucle (P2)** — *Codex `canvas`*. Nuevo `:source:canvas` (JVM): cadena de responsabilidad
    Apple Music → Tidal (se valida el artista) con caché LRU de 64 + archivo JSON y caducidad de URL. Si no hay
    canvas, `YouTubeCanvasProvider` toma un clip de 7 s (`ClippingConfiguration`) del vídeo oficial en 1080p/720p,
    empezando en el estribillo (línea de letra más repetida) o en el centro. Dos ExoPlayer en ranuras alternas con
    *crossfade* de 350 ms en el bucle, `SimpleCache` propia de 200 MB y precarga de la siguiente canción. Solo el
    clip de YouTube respeta "solo Wi-Fi" (los canvas son de pocos cientos de KB). Se eliminaron `VideoSync`, el
    controlador de vídeo completo y el modo "vídeo completo" (se pierde también la transición compartida de la
    portada del fondo antiguo). **Spotify Canvas no se integró**: la integración de Spotify existente no ofrece una
    consulta de canvas verificable sin endpoints privados. Técnicas tomadas de Echo Music (GPL-3.0), acreditado
    en cabeceras y README.
    *Claude*: si un canvas falla al reproducir, `onPlayerError` invalida su entrada de caché
    (`CanvasChain.invalidate`) para no quedarse con una URL caducada; arregló los hallazgos de detekt.
45. **Inicio sin colores genéricos ni texto duplicado (P6, P12)** — *Codex `home-covers`*. `Playlist.artworkUrls`
    (último campo) con hasta 4 carátulas reales; `MixCover` dibuja una pila de discos sobre la carátula principal
    desenfocada (API 31+) o reducida a 8 px con velo (< 31 y Tinta), cacheada como bitmap (LRU 16 MiB, clave = id +
    URLs + fondo + tema). Desaparecen `mixColors` y `moodColor`. Sin historial, los mixes se rellenan con Novedades
    del catálogo; si no hay carátulas, el mix no se muestra. Cada tarjeta muestra su nombre una sola vez (el título
    va dentro de la portada; debajo, "N canciones · artistas"); las etiquetas de Top Picks no repiten el título
    (`distinctPickLabel`). Ánimos con carátula real (`moodArtwork`) y velo del tema.
    *Claude*: quitó el candado global que serializaba la generación de todas las portadas (las descargas iban de
    una en una), añadió `onError` a `Artwork` para que un fallo no deje el *shimmer* para siempre y cacheó la
    medida de las etiquetas de la barra.
46. **Etiqueta "Novedad…" (P13)** — *Codex `home-covers` + Claude*. Codex repartió el ancho de la píldora en
    proporción a la medida de cada etiqueta. Su `NavigationLabel` escalaba la fuente con una regla de tres y el
    test nuevo (`NavigationLabelTest`, fuente al 130 % en 6 temas) **fallaba** (el ancho de los glifos no escala
    lineal). *Claude* la reescribió con `BasicText(autoSize = TextAutoSize.StepBased(7 sp…label, 0.25 sp))`.
47. **Texto fantasma al colapsar (P14)** — *Codex `home-covers`*. El desvanecimiento usa la altura real medida
    del bloque (`onSizeChanged`) y `drawWithContent { clipRect(top = offset) }` recorta lo que entra bajo la barra
    (así tampoco llega a la fuente de Haze); tinte de la barra al 92 % y progresivo 1 → 0.85.
48. **Reproductor (P3, P4, P5, P10, P11)** — *Codex `player-ui`*. Controles anclados abajo (el espacio libre
    queda arriba, sobre el canvas); la línea actual de la letra vive en una caja fija de 3 líneas con *auto-size*
    (búsqueda binaria) y elipsis, `AnimatedContent` con `SizeTransform` que no cambia la altura; scrim negro al
    55 % + sombra de texto (contraste 4.74:1 sobre portada blanca, `CurrentLyricLineTest`); título y artista en
    una línea con `basicMarquee` (elipsis con movimiento reducido) en todos los layouts; la franja roja "Vista
    previa de la letra" se sustituye por un tirador de 48 dp ("Abrir letra", deslizar o tocar) con el color
    dominante apagado de la portada. Componentes compartidos en `PlayerControls.kt` (metadatos, transporte,
    acciones, tirador). Test de posición Y del botón play con títulos/letras cortos y largos.
    *Claude*: reparó la compilación (Codex quitó imports de `getValue`/`setValue` y usó un `LocalContentColor`
    inexistente), un `BoxWithConstraints` sin usar (lint) y detekt.
49. **"Solo funciona Cine" (P7)** — causa raíz encontrada por *Claude* (Codex no la confirmó). La persistencia,
    el `Flow` de ajustes y `resolvePlayerLayout` funcionaban; el problema es de precedencia: desde v2
    `UserSettings.playerLayout = "CINEMATIC"` es un valor **explícito**, que gana siempre al layout del tema. El
    editor de temas ofrece "Layout del reproductor" y la galería muestra el layout de cada tema, pero ese valor
    nunca se aplicaba. Ahora, si el usuario cambia el layout en el editor, "Guardar y aplicar" pasa a "Según el
    tema" (`settingsAfterThemeSave`, con test); si no lo toca, se respeta su elección. Además (*Codex*): el selector
    de Ajustes > Reproductor aplica al instante con chips y muestra una vista previa con el reproductor real,
    el canvas se activa solo en Cine (`FullPlayer` controla `CanvasActive` según el layout) y los paneles se
    reinician al cambiar de layout.
50. **Créditos (P9)** — *Claude*. `OndaraAuthor` (nombre, GitHub, Instagram) en `feature/account/Credits.kt`:
    pantalla "Acerca de Ondara" (logo con tokens, versión, botones que abren la app de Instagram o el navegador),
    pie en la hoja de Cuenta, último paso del onboarding y sección "Autor" del README.

## Estado de verificación (2026-11-18, v3)

| Comprobación | Resultado |
|---|---|
| `./gradlew :app:assembleDebug` | OK |
| `./gradlew test` | 287 tests, 0 fallos (3 omitidos: los *live*, opt-in) |
| `recordRoborazziDebug` (módulo a módulo) | 8 módulos; reproductor: 6 layouts × 7 temas + Cine; Inicio, Buscar, Biblioteca, Letras, Cuenta, Artista, showcase y app |
| `./gradlew detekt` | sin hallazgos |
| `./gradlew :app:lintDebug` | 0 errores |
| Dispositivo (`adb devices`) | ninguno conectado: nada verificado en hardware |

## Estado de verificación (2026-11-17, v2)

| Comprobación | Resultado |
|---|---|
| `./gradlew :app:assembleDebug` | OK (APK ~27 MB) |
| `./gradlew test testDebugUnitTest` | 229 tests, 0 fallos (3 omitidos: los *live*, opt-in) |
| `recordRoborazziDebug` | 7 pantallas × 7 temas (49 capturas) + showcase por tema |
| `./gradlew detekt` | sin hallazgos |
| `./gradlew :app:lintDebug` | 0 errores, 9 avisos (JavaScript del WebView de inicio de sesión, sugerencias KTX, versiones) |
| `ONDARA_LIVE=1 … LiveResolverTest` | NewPipe e InnerTube devuelven URLs reproducibles (v1) |

## Lo que no se pudo verificar en este entorno

No había dispositivo ni emulador (máquina sin KVM configurado y con 9 GB de RAM):

- La app **no se ejecutó en un dispositivo**. Está verificado: compilación, tests unitarios, screenshots
  Roborazzi del sistema de diseño, la prueba de humo de la app completa sobre Robolectric y la resolución de
  URLs contra YouTube real desde la JVM. **La reproducción de audio de extremo a extremo (ExoPlayer, servicio,
  notificación, crossfade, descargas) y el reproductor a pantalla completa no se han ejecutado nunca.**
- Los objetivos medibles (salto < 300 ms pre-resuelto, frames lentos < 1 %, arranque < 600 ms,
  120 fps) **no están medidos**. `:benchmark` compila y contiene los tests para medirlos con
  `./gradlew :benchmark:connectedBenchmarkReleaseAndroidTest` en un dispositivo real.
- El Baseline Profile incluido (`app/src/main/baseline-prof.txt`) está escrito a mano con las rutas
  críticas; el generador (`BaselineProfileGenerator`) lo regenera en un dispositivo.
- Android Auto y el widget no se probaron en hardware.
- **v3 sin dispositivo**: el crasheo de búsqueda se corrigió sobre la causa más probable (no había stacktrace) y
  su test Robolectric no se ejecutó contra el código antiguo; los endpoints de canvas de Apple Music y Tidal, el
  clip de YouTube, el *crossfade* del bucle y la caché de 200 MB; el desenfoque real de las portadas de mix
  (API 31+); el marquee y el gesto del tirador de letra en un dispositivo.
- **v2 sin dispositivo**: inicio de sesión real en YouTube Music y Spotify (WebView, Custom Tabs, cookies),
  la sincronización con WorkManager, el vídeo de fondo del layout Cine (segundo ExoPlayer, sincronía,
  Wi-Fi), el tramado de vídeo en Tinta, el desenfoque progresivo de Haze y las animaciones de la barra
  inferior solo están verificados por compilación, tests JVM/Robolectric y capturas.

## Trabajo futuro

Fuera de alcance de la v0.1, con la interfaz ya definida en `core/domain/Future.kt`:

- **Reconocimiento de canciones** → `SongRecognizer`.
- **Escucha en grupo sincronizada** → `ListenTogetherSession` + `SyncEvent` (requiere servidor propio).
- **Escritorio (Compose Multiplatform)**: `:core:model`, `:core:domain`, `:core:network` y `:source:*`
  ya son JVM puro sin Android; habría que portar `:core:designsystem` y dar otra implementación de `PlayerController`.

Otros pendientes: PoToken propio como estrategia adicional, descarga por rangos para evitar
*throttling*, Google Cast, portadas en el widget.

## Decisiones v4

51. **Cine y ciclo de vida**. Se eliminó el estado local que alternaba la visibilidad de los controles y la
    animación que lo consumía. Ese valor sobrevivía mientras la composición seguía activa, incluso al cambiar
    de canción o volver del segundo plano. La portada y las ranuras `TextureView` quedan detrás de los controles.
    El doble toque conserva los saltos de 10 s. La regresión usa una Activity de Robolectric y cambia al estado
    `CREATED` antes de volver a `RESUMED`.
52. **Reproductor desplazable**. El bloque principal mide lo mismo que el viewport en los seis layouts y
    consume sus insets dentro de ese bloque. La vista previa, los créditos y el artista empiezan después.
    La vista previa sincronizada consulta el índice en O(log n) y dibuja una ventana de hasta cinco líneas.
    `MarqueeText` mide en O(n) al cambiar el texto, el estilo o el ancho y aplica la máscara solo si hay desborde.
53. **Letras completas**. La vista se superpone a todo el reproductor e incluye su propio encabezado con insets.
    El arrastre hacia abajo en el encabezado, o desde el inicio de la lista, cierra la vista. El fondo ocupa el
    área bajo ambas barras del sistema.
54. **Reproducción en Cine**. El audio es el único modo de reproducción. El fondo conserva el canvas
    silenciado en bucle, con portada de respaldo. El clip de YouTube sigue la política de Wi‑Fi. Si el
    proveedor solo entrega un stream con audio integrado, se usa el mismo recorte con la pista de audio desactivada.
55. **Foto de perfil**. El Photo Picker entrega una URI temporal al recortador. Solo la ruta del PNG, los ajustes
    de efecto y la revisión se persisten al final de `UserSettings`. El recorte se guarda de forma atómica con
    un máximo de 1024 px. La caché del efecto usa la foto, la revisión, los tonos y el tamaño como clave. Procesa
    el Bayer 4×4 en O(n²) sobre un mosaico de n×n y lo amplía sin interpolación.
56. **Detalle inmersivo**. Palette conserva extremos claros y oscuros y calcula el dominante de la franja
    superior. El tinte de los botones garantiza AA incluso en zonas de la portada con luminancia opuesta.
    El héroe se recorta en la fase de dibujo antes de invadir la barra, que reutiliza los controles superiores.
57. **Navegación**. La selección usa la jerarquía de destinos tipados. Las pantallas de Cuenta se abren encima
    de la pestaña y el historial ordinario las devuelve a ella. Cambiar de pestaña descarta el tramo anterior
    sobre Inicio. Tocar Inicio hace pop a su entrada raíz y dispara el desplazamiento al comienzo.

58. **Importación de Spotify**. La paginación experimental avanza por el número de entradas recibidas
    antes de filtrar. Una respuesta incompleta se trata como error. Si falla una lista o «Me gusta»,
    se conserva la copia local y se importan las demás colecciones. Para canciones difíciles se prueba
    una segunda búsqueda con el título normalizado y se mantiene el umbral de aceptación.

59. **Inicio de sesión en Spotify**. «Iniciar sesión en Spotify» abre directamente el formulario del
    servicio y utiliza la conexión web existente. Tras validar la sesión se encola una importación.
    La conexión oficial con Client ID queda en las opciones avanzadas. El lector web solo se monta
    tras pulsar el botón y se libera al salir.

## Decisiones v5 (audio profesional, velocidad, búsqueda en vivo y gestos)

Reparto: Codex CLI escribió `audio-calidad` y casi todo `perf-arranque` hasta agotar su cuota. Claude revisó e
integró esas dos tareas y, con autorización del usuario, escribió el resto directamente en la rama.

60. **Velocidad de arranque**. El orden de estrategias pasa a Extension → InnerTube → NewPipe. Ahora compiten
    en paralelo y gana la de mayor prioridad que responda dentro de una ventana de 800 ms, así que NewPipe
    (descarga del JS del reproductor más Rhino) deja de bloquear. `DefaultLoadControl(15 000, 50 000, 600, 2 000)`.
    Se precargan las dos canciones siguientes con `CacheWriter` (256 KiB cada una). El canvas resuelve sus
    proveedores en paralelo, sin `Mutex` global, con caché en Room. `DefaultPreloadManager` se descartó porque el
    crossfade usa dos ExoPlayers y no comparte el precargado.
61. **Calidad de audio**. Se elige el itag por calidad, con preferencias separadas para Wi‑Fi y datos móviles.
    La clave de caché del streaming es `id@CALIDAD`, así que cambiar de calidad nunca sirve bytes de otra. Las
    descargas siguen con la clave `id`. El indicador del menú muestra códec, kbps, kHz y bits (en lossless).
    Los archivos locales sin pérdida se reproducen tal cual.
62. **Motor del ecualizador propio**. Usa biquads RBJ en TDF‑II con doble precisión. Los coeficientes se
    interpolan durante 50 ms en bloques de 16 muestras y la activación usa un fundido húmedo/seco, así que no hay
    clics. Tras el preamplificador automático va un limitador look‑ahead de 1,5 ms a −0,3 dBFS y un soft‑clip
    tanh, de modo que |y| < 1 siempre. El procesador solo existe con el interruptor general encendido; calcula en
    float pero **entrega la misma codificación que recibe** (16 bits con dither TPDF). Forzar la salida float
    rompía «saltar silencios» de Media3, que solo acepta 16 bits: ninguna canción sonaba (corregido en 3be0888). Apagado, la ruta es bit a bit y se permite offload. Cambiar el interruptor
    reconstruye la cadena de audio (≈100 ms de silencio, aceptado frente a pagar float siempre).
63. **Perfiles por salida**. Hay un perfil por salida (altavoz, cable, USB y cada dispositivo Bluetooth por
    nombre), detectado con `AudioDeviceCallback`. Si hay varias salidas, la prioridad es BT > USB > cable >
    altavoz. Todo se guarda en `files/audio-effects.json`. Se incluyen 12 presets con nombres propios, sin
    marcas. AutoEq se descarga solo bajo demanda (índice en caché 7 días); se acredita AutoEq (MIT).
    Ondara abre y cierra la sesión de control de efectos para que funcionen los efectos del fabricante, y usa el
    `Spatializer` del sistema en Android 12L+.
64. **Pantalla del ecualizador**. Arriba están el interruptor general, la salida con su perfil y AutoEQ.
    Debajo, la curva en vivo: eje logarítmico de 20 Hz a 20 kHz, interpolada 180 ms entre estados. En modo
    paramétrico sus puntos se arrastran, y el gesto solo se captura si empieza sobre un punto para no robar el
    scroll. Pestañas Simple/Gráfico/Paramétrico. Los presets se pueden guardar, renombrar y eliminar.
    Le siguen Espacialidad, Efectos y el panel de efectos del sistema. Mantener presionado «Original» activa el
    bypass A/B con fundido. Se llega desde Ajustes, desde el menú ⋯ del reproductor o manteniendo presionado el
    botón de la cola. La antigua sección de bandas de `android.media.audiofx.Equalizer` desapareció;
    `UserSettings.equalizer` se conserva por compatibilidad del protobuf.
65. **Búsqueda en vivo**. Mientras se escribe se muestran las sugerencias de InnerTube con el «mejor resultado»
    (fila con ▶ que reproduce sin salir). La consulta se normaliza (tildes, mayúsculas, espacios). Cuando YouTube
    corrige, aparece «Mostrando resultados para X · Buscar en su lugar Y», que repite con los parámetros
    exactos. Si la consulta coincide con un artista se muestra su tarjeta grande. Las búsquedas recientes, con
    portada, se guardan en Room (`recent_search_items`, migración automática 3 → 4).
66. **Modo vídeo**. Un selector discreto «Canción · Vídeo» solo aparece si la canción tiene vídeo. Todas las
    transiciones pasan por `VideoModeMachine`, pura y probada; el controlador solo ejecuta sus efectos. Hay un
    único ExoPlayer silenciado: se reutiliza al cambiar de canción y se libera al salir del modo. La sincronía
    corrige la velocidad entre 0,98× y 1,02× y solo hace seek con desfases de más de 1,5 s. El audio nunca se toca.
67. **Desenfoque progresivo**. En los tres layouts (Cine, completo y Bento), en API 31+, el fondo se
    dibuja dos veces: nítido, y desenfocado con una máscara en degradado (`SRC_IN`). Todo ocurre en GPU, sin
    coste de CPU. Los temas mate y API < 31 usan un velo del color dominante.
68. **Deslizar = reproducir a continuación**. `SwipeToQueue` usa `AnchoredDraggable` horizontal entre 0 y el
    50 % del ancho, con umbral posicional de 0,6, lo que equivale al 30 % del ancho. Al cruzarlo hay háptica y el
    icono crece. Al soltar vuelve con un spring. Solo consume arrastres horizontales tras la pendiente táctil,
    así que el scroll vertical y el asa de reordenar siguen intactos. La acción llega por `LocalSongSwipe`: la
    app la provee y muestra un snackbar con Deshacer, que quita actual+1 solo si sigue siendo esa canción. La
    cola la sustituye por «mover detrás de la actual», y Deshacer la devuelve a su sitio. Cubre `SongRow`, por
    lo que también `MusicItemRow` (búsqueda, álbum, playlist, artista, biblioteca, recientes, radio y cola), más
    las filas inmersivas y las de búsqueda en vivo y recientes.

69. **Modo ligero para gama baja**. `DevicePerformance` (`core/designsystem/theme/Performance.kt`) clasifica
    el equipo una vez por proceso, en O(1): gama baja si el sistema lo marca *low RAM*, ≤ 4 GB de RAM, ≤ 4
    núcleos, solo núcleos de eficiencia (`CPU part` A53/A55/A35/A7/A510/A520 en `/proc/cpuinfo`, p. ej. Helio
    G35 o Snapdragon 4xx), núcleo más rápido < 2,1 GHz (Helio G85, Snapdragon 4 Gen 1) o Android ≤ 9.
    `UserSettings.performanceMode` (último campo: AUTO / LITE / FULL) deja forzarlo en Ajustes → Apariencia.
    Con el modo activo, `OndaraTheme(lite = true)` pone `materials.blur = 0` (todo el vidrio de Haze y el
    desenfoque progresivo pasan a su versión mate, ya existente) y `OndaraTheme.blurEffects` es `false`, así que
    los `Modifier.blur` de 48–90 dp a pantalla completa se sustituyen por `SoftBlurArtwork` (`core/ui/SoftBlur.kt`):
    la portada se decodifica a 64 px con Coil y se desenfoca una vez en CPU (3 pasadas de caja ≈ gaussiana, O(p),
    ~1 ms) con caché LRU. Estirar una miniatura sin más se veía mal: las de YouTube ignoran el tamaño de la URL
    (salían nítidas) y las de 24 px quedaban en manchas. Además:
    sin vídeo de fondo en Cine (dos ExoPlayer de vídeo), mesh gradient quieto, sin grano, *skeletons* estáticos,
    transición de tema por fundido, portadas ≤ 720 px sin fundido, progreso del mini-reproductor a 4 Hz y la
    calidad automática del modo vídeo topada en 480p. Fuera del modo ligero también se dejó de pedir fotogramas
    en reposo: el vinilo parado, las barras de "sonando" sin animación, los *skeletons* con movimiento reducido
    y el progreso del mini-reproductor en pausa (1 consulta/s). Coil, en gama baja por hardware, usa el 15 % de
    la RAM de la app y sin *crossfade*. **R8 sigue desactivado** (decisión 24): es la mejora pendiente más grande
    para gama baja, pero exige probar el APK minificado en un teléfono.

### Tiempos antes / después (v5)

| Métrica | Antes | Después | Cómo se midió |
|---|---|---|---|
| Resolver el audio de una canción nueva | NewPipe primero: 1 400–2 950 ms (≈6 s en el teléfono) | InnerTube gana: 170–420 ms | `LivePerfTest` en JVM de escritorio, red real |
| Carrera de estrategias (tiempo virtual) | 2 000 ms (cadena secuencial) | 300 ms | Test con `kotlinx-coroutines-test` |
| Buffer antes de sonar | 2 500 ms (por defecto) | 600 ms | Configuración de `LoadControl` |
| Siguiente canción | Solo URL pre-resuelta y buffer de 2,5 s | URL + 256 KiB en caché para i+1 e i+2; buffer de 600 ms desde disco | Diseño; objetivo < 300 ms |
| Canvas de dos canciones seguidas (tiempo virtual) | 1 000 ms (Mutex global y proveedores en serie) | 500 ms | Test de `CanvasChain` |
| Procesado del EQ (10 s de audio estéreo, 10 bandas + efectos) | — | 266 ms en JVM (≈37× tiempo real) | `EffectsEngineTest` |

**Nada de esto se midió en un teléfono**: no había dispositivo ni `adb` en este entorno.


## Decisiones v6 (modo ligero inteligente, Lossless, música local, DAC USB e insignias)

Reparto: Claude dirige, revisa, integra y hace commit; Codex (orquestador T3, worktree aislado) implementó
`ligero-auto` y parte de `local-biblioteca` hasta agotar su cuota; Claude completó el resto.

70. **Gobernador de rendimiento** (`core/domain/perf`, `app/AppPerformanceGovernor.kt`). JankStats alimenta
    ventanas de 5 s *con interacción*. Dos ventanas seguidas con > 15 % de fotogramas con tirón y p95 > 1,5× el
    presupuesto del refresco actual bajan un nivel (FULL → LIGHT → MINIMAL). Se ignoran los 5 s del arranque en frío
    y los 500 ms tras cada navegación. Subir exige varias ventanas limpias (histéresis); el nivel y el % de tirones
    se recuerdan entre sesiones. El estado térmico y el ahorro de batería fuerzan un nivel mínimo. Política pura y
    probada (13 tests); la preferencia manual AUTO/LITE/FULL de v5 sigue mandando sobre el automático.
71. **Insignia de calidad** (`badgeFor`, `QualityPill`). Hi‑Res = códec sin pérdida con ≥ 24 bits o > 48 kHz
    (DSD siempre); Lossless = sin pérdida en el resto; un códec con pérdida **nunca** lleva insignia, aunque la
    fuente lo declare. Diseño propio (píldora con borde de 1 dp y tipografía mono); no se usa el logotipo Hi‑Res
    AUDIO (marca de la Japan Audio Society). Al tocarla se abre «Información de audio» con fuente, códec, bits,
    frecuencia, salida y estado bit a bit. «Bit a bit» solo aparece con confirmación (`BitPerfectState.BIT_PERFECT`);
    si no se puede comprobar se muestra «No verificable».
72. **Servidores propios** (`:source:servers`). Subsonic/OpenSubsonic (token + sal, y `enc:` si el servidor
    responde con el error 41), Jellyfin (usuario/contraseña o `token:<clave API>`) y extensiones HTTP con el
    protocolo manifest/search/stream de Echo Music. Las extensiones **no ejecutan código**: solo JSON, solo URLs
    http(s), cuerpo ≤ 2 MB. `servers.json` no guarda secretos; las contraseñas van cifradas al `SecretStore`
    (Keystore). Los ids de canción son `srv.<id>:<id remoto>`. `pickCandidate` elige la calidad pedida, si no la
    mejor inferior y si no la superior más cercana. Lossless solo se ofrece cuando el original es sin pérdida;
    una transcodificación nunca se etiqueta como Lossless. Las URLs con credenciales no se cachean.
73. **Qobuz, Deezer, Tidal**: no integrados. Sus APIs de streaming sin pérdida exigen acuerdos de socio que el
    proyecto no tiene, y el prompt prohíbe endpoints no autorizados o eludir DRM.
74. **Biblioteca del dispositivo** («En este dispositivo», `LocalLibraryScanner`, Room v5). MediaStore con
    escaneo incremental por generación (Android 11+) o por fecha de modificación, más carpetas SAF elegidas por el
    usuario (SAF no tiene generaciones: se visita el árbol y solo se abren los archivos modificados). Formatos:
    los que extrae Media3 (FLAC, ALAC/AAC en MP4, WAV, MP3, Opus, Vorbis). El decodificador FFmpeg de jellyfin
    (`media3-ffmpeg-decoder`) amplía los **códecs** dentro de esos contenedores (p. ej. ALAC en dispositivos sin
    decodificador), pero **APE, WavPack y DSF/DFF se indexan y no se reproducen**: Media3 no tiene extractores para
    esos contenedores. Queda pendiente (extractor propio o DSD→DoP en el driver USB); `dsdConverted` ya existe en
    el modelo para cuando haya ruta DSD.
    **Precisión**: bits y frecuencia se leen del STREAMINFO de FLAC (exacto) o de `MediaFormat`; si el formato no
    los declara se dejan vacíos en vez de inventarlos. Los archivos sin pérdida se entregan en float/alta
    resolución con `DeviceAudioSink`, que solo pasa a la ruta procesada (16 bits) si el EQ o «saltar silencios»
    están activos. **Limitación conocida**: en la ruta de alta resolución Media3 no aplica procesadores, así que
    el medidor de amplitud del tema Neón no recibe ese audio. Letras: `.lrc` hermano del archivo o etiqueta
    LYRICS; ReplayGain desde las etiquetas.
75. **Búsqueda en proveedores**. La búsqueda consulta en paralelo todos los proveedores (local y servidores),
    4 s máx. por proveedor y 8 resultados cada uno, y muestra una sección por fuente; un proveedor lento o caído no
    retrasa a los demás.
76. **Driver USB propio** (`core/usbaudio`, experimental). Solo la base JVM: parser UAC1/UAC2, elección del
    ajuste alternativo sin truncar bits nunca, empaquetador isócrono con acumulador racional exacto (44 100
    fotogramas exactos por segundo), realimentación asíncrona (±1 %) y DoP v1.1. La transferencia isócrona en sí
    necesita código nativo (usbfs/libusb) y el NDK, que no está instalado en este entorno.
77. **Vídeo de fondo en el modo ligero** (`videoPlan`, `HardwareVideo`, `CanvasControllerImpl`). LIGHT **conserva**
    el canvas: una sola ranura (un decodificador; el bucle lo hace `REPEAT_MODE_ONE` sobre el recorte, sin el cruce de
    350 ms), `MediaCodecSelector` que solo deja decodificadores de vídeo por hardware (API 29+ `isHardwareAccelerated`
    y no `isSoftwareOnly`; antes, por prefijo `OMX.google.`/`c2.android.`), clips de YouTube ≤ 540p (720p si el
    decodificador AVC admite 1280×720 a 30 fps y el equipo no es de gama baja), ≤ 30 fps en la selección de pistas,
    precarga solo con Wi‑Fi y nunca a la vez que el modo vídeo (el canvas se libera). Sin hardware → portada
    estática. MINIMAL libera los reproductores (ningún decodificador reservado). La cola o la letra a pantalla
    completa detienen el canvas en todos los niveles. En LIGHT el vídeo no anima su alfa: una capa de portada
    encima se desvanece al primer fotograma. **Se mantiene `TextureView`**: el bloque nítido del fondo se compone
    *offscreen* con una máscara en degradado (`DstIn`) sobre la portada desenfocada; un `SurfaceView` perfora la
    ventana y no participa en esa composición (el vídeo quedaría tapado o con un corte duro). A ≤ 540p el coste de
    la copia extra de `TextureView` es pequeño frente a lo que ya se ahorra (un decodificador menos, resolución y
    fps topados). Límites: un canvas ya guardado en Room conserva su URL hasta caducar; Apple Music/Tidal sirven un
    único MP4 (el tope de altura no los cambia); un clip de 60 fps con una sola pista no se puede topar desde la
    selección de pistas. Cada cambio de plan se registra con `Log.d("OndaraPerf", "canvas …")`.
78. **DAC USB y bit-perfect oficial** (`AudioRouteMonitorImpl`, `UsbAudioLogic`, Ajustes › Salida USB). Hay un
    único `AudioDeviceCallback` en la app (los perfiles de EQ por salida se suscriben a él). Un DAC
    (`TYPE_USB_DEVICE`/`TYPE_USB_HEADSET`) se publica con sus frecuencias, profundidades (float = −32) y canales.
    El fabricante se lee de `UsbManager.deviceList` emparejando por nombre: listar no pide permiso;
    `manufacturerName` puede lanzar `SecurityException` sin permiso en algunas versiones y entonces se omite.
    **No se pide permiso USB**: solo lo necesitaría el driver propio (decisión 76), que aún no transmite. El
    manifiesto declara `android.hardware.usb.host` opcional y `USB_DEVICE_ATTACHED` con `<usb-device class="1"/>`.
    Ese filtro casa con la clase del dispositivo **o** con la de cualquiera de sus interfaces
    (`UsbDeviceFilter.matches`), así que vale para los DAC compuestos de clase 0. Al conectar se muestra un aviso
    propio («DAC USB conectado: …»).
    Bit a bit (API 34+): con el formato **real** de cada `AudioTrack` (`AnalyticsListener.onAudioTrackInitialized`)
    se busca en `getSupportedMixerAttributes` un mezclador `MIXER_BEHAVIOR_BIT_PERFECT` con exactamente esa
    codificación, frecuencia y máscara. Si existe, se pide con `setPreferredMixerAttributes(USAGE_MEDIA)` y se
    recrea el `AudioTrack` (≈100 ms de silencio cada vez que cambia el formato, p. ej. 44,1 → 96 kHz).
    `BIT_PERFECT` solo aparece cuando `OnPreferredMixerAttributesChangedListener` confirma ese mezclador; un
    mezclador a otra frecuencia da `RESAMPLED` y el resto, `UNVERIFIABLE`. Con el interruptor encendido y un DAC
    conectado la cadena es limpia: sink de alta resolución sin el procesador de EQ (solo el `TeeAudioProcessor`
    pasivo del medidor), sin saltar silencios, volumen digital 1,0 (sin normalización), velocidad 1, sin
    crossfade, sin offload y espacialización `NEVER`. El mezclador se libera al apagar el interruptor, al
    desconectar el DAC y al destruirse el servicio. **Sin verificar en un teléfono**: no había dispositivo ni DAC en
    este entorno. Solo están probados en JVM el mapeo, la elección del mezclador y la máquina de estados.
79. **Correcciones tras la primera prueba en un teléfono de gama baja** (informe del usuario: canciones que
    saltaban solas tras "Cargando", modo ligero más lento que en v5 y modo automático con tirones).
    - *Saltos*: v6 dejaba la ruta float/alta resolución por defecto, así que Media3 pedía PCM float a **todos** los
      decodificadores (también Opus/AAC de YouTube). En muchos equipos de gama baja eso falla con
      `ERROR_CODE_DECODING_FAILED`, que no es un error "de tubería" y por tanto saltaba la canción.
      `LosslessFloatAudioRenderer` fuerza 16 bits salvo en FLAC/ALAC/PCM, y `DeviceAudioSink` solo usa la ruta de alta
      resolución con PCM de más de 16 bits. YouTube vuelve a la ruta exacta de v5. Además, APE/WavPack/DSF/TTA/MPC/WMA ya
      no se listan (sin extractor fallaban al cargar y saltaban).
    - *Modo ligero*: en gama baja LIGHT vuelve a ser el de v5, sin vídeo de fondo (`videoPlan` y `canvasAllowed`). El
      vídeo optimizado de la decisión 77 queda solo para equipos capaces que bajan a LIGHT.
    - *Automático*: el gobernador arranca ya en el nivel del hardware (antes era FULL hasta leer ajustes y refresco).
      En gama baja una sola ventana con tirones graves (> 30 % y el 10 % de los fotogramas por encima de 1,5× el
      presupuesto) baja de nivel; en equipos capaces se siguen exigiendo dos ventanas (un pico aislado no cuenta).
    Causas deducidas del código y del síntoma: no hubo logcat del teléfono. Pendiente de confirmar con el usuario.
    *Revisado en la decisión 80*: el usuario pidió conservar los clips en el modo ligero.
80. **Segunda ronda de rendimiento (petición del usuario)**: optimización general, ligero por defecto en Helio y gama
    muy baja, y **clips y portadas animadas también en el modo ligero**.
    - *Detección por SoC*: `BudgetSoc` (core:model) reconoce todos los MediaTek Helio (MT6739…MT6789 y "helio"),
      Unisoc/Spreadtrum, Snapdragon 4xx/6xx antiguos y Exynos 850/7884/7904 a partir de `Build.SOC_MODEL`,
      `HARDWARE`, `BOARD` y `/proc/cpuinfo`. `DevicePerformance.isLowEnd` y `HardwareVideo.lowEnd` lo usan, así que un
      Helio G99 con 8 GB arranca en LIGHT. `GovernorPolicy.initialTier` mira la gama baja antes que
      `MEDIA_PERFORMANCE_CLASS`.
    - *Vídeo*: `videoPlan` vuelve a dar clip en LIGHT y MINIMAL. En gama baja o MINIMAL va a ≤ 480p, ≤ 30 fps, una sola
      ranura y solo hardware. MINIMAL nunca precarga. Solo se apaga con el modo vídeo, sin decodificador por hardware
      o con "quitar animaciones" del sistema (`rememberReduceMotion`, no la reducción que MINIMAL fuerza en el tema).
      El vinilo también gira en ligero.
    - *General*: `PlayerViewModel.positionFlow()` es un único flujo; antes cada recomposición creaba uno nuevo. El
      tipo `fluido` (unido a debug en la 95) es como release (no depurable, aplica el perfil base) con la clave y el id de
      debug, así que se instala encima del APK de depuración. Un APK depurable hace que Compose vaya bastante más
      lento en gama baja.

## Decisiones v7 (motor de salida de audio profesional)

Reparto: Claude audita, diseña interfaces, revisa línea por línea (hilo de tiempo real, anillo, conversión de
formato, dither, feedback isócrono), compila, prueba e integra; Codex (orquestador T3, worktree aislado) escribió
el código pesado de `driver-nucleo` y `dsp-limpio` hasta agotar su cuota (las terminó Claude). Mediciones:
`docs/audio/MEDICIONES_v7.md`; auditoría previa: `docs/audio/AUDITORIA_driver_v6.md`; informe: `docs/INFORME_v7.md`.

```
 decodificador (Media3) ──► DeviceAudioSink ─┬─► UsbDirectAudioSink ─┬─ BIT_PERFECT ─► IsoStream (usbfs, C++) ─► DAC
   FLAC/ALAC/PCM/MP3…        (elige ruta)    │   (recorte gapless,   └─ PROCESSED ──► ResamplingIsoStream
                                             │    hash, MD5 FLAC)          (libsoxr VHQ → limitador −1 dBTP → TPDF)
                                             ├─► AudioTrack + mezclador bit-perfect de Android 14 (opción)
                                             └─► AudioTrack del sistema (resto de salidas)
 OutputPolicy (pura) decide el modo; SignalPathBuilder publica solo lo que el sink hace de verdad.
```

81. **usbfs propio, no libusb.** El motor isócrono (`:core:usbdriver`, C++) habla con el kernel por `ioctl` de
    usbfs sobre el descriptor que da `UsbDeviceConnection`. libusb en Android acaba en esos mismos `ioctl` y
    añadiría ~25 000 líneas, otra capa de hilos y su propio bucle de eventos. Se conservó el motor de v6 corregido
    (auditoría): feedback anclado al nominal (±1 %, EMA 1/8, ppm publicadas), controles sin locks por número de
    secuencia + `eventfd`, `SCHED_FIFO` o `nice −19`, ADPF desde un hilo auxiliar (puede entrar en Binder), UAC1,
    UAC2 y UAC3 en su perfil compatible, Clock Selector, quirks en JSON. Hilo USB: sin asignaciones, locks, logs
    ni JNI. Complejidad: O(n) por paquete, anillo SPSC O(1) por operación.
82. **Principios de la salida.** (1) Bit a bit por defecto; (2) proceso en `double`; (3) como mucho **una**
    conversión de frecuencia, la de Ondara (libsoxr VHQ), nunca la de Android encima; (4) dither TPDF solo cuando
    se procesa o se pierde precisión; (5) nunca recortar: limitador true-peak ×4 a −1 dBTP siempre que haya
    ganancia positiva **o** re-muestreo; (6) la UI solo afirma lo comprobado.
83. **Política de ruta** (`OutputPolicy`, pura y probada). BIT_PERFECT si el DAC admite formato y frecuencia y no
    hay procesamiento; DIRECT si se entrega sin Android pero no se puede afirmar bit a bit (float de profundidad
    desconocida); PROCESSED cuando Ondara procesa (EQ, ganancia, SRC); SYSTEM para el resto. Si el DAC no admite
    la frecuencia, `bestRate` elige el múltiplo entero de la **misma familia** (44,1 → 88,2, no 96) y si no, la
    más alta. El preamp y ReplayGain se aplican por hardware (Feature Unit en dB, cuantizado a 1/256 dB) cuando el
    DAC lo permite, sin romper el bit a bit; si no, se informa la pérdida en la ruta, nunca en silencio.
84. **DSP nativo** (`:core:dsp`, C++, una llamada JNI por bloque desde el hilo de Media3, nunca desde el USB).
    libsoxr 0.1.3 CR64 vendorizado (LGPL-2.1, FIFO preasignadas), VHQ con precisión 32 bits; limitador FIR
    polifásico ×4 con margen cos(π/8), anticipación 1,5 ms y mínimo deslizante O(1) amortizado; TPDF con
    xorshift128+ y conformado Lipshitz (44,1) / Shibata (48) de las tablas de SoX. Nulo bit a bit si la ruta es
    neutra. Se eligió C++ frente a Kotlin para medir con `ctest` en el host y por coste en gama baja (2,5–3,5 % de
    tiempo real en un Ryzen 3 de portátil). Corrección de revisión: el SRC no activaba el limitador.
85. **Verificación bit-perfect por hash.** El hilo USB calcula xxHash64 de lo que **salió** en URB completadas
    sin error, en forma canónica (int32 con los `validBits` de arriba), así que 16 bits en ranura de 24/32 da el
    mismo hash que la fuente. Puntos de control exactos por fotograma publicados con un seqlock de un escritor;
    `publishIfReached` cubre el punto final pedido con el anillo vacío. La posición se publica con release y se
    lee con acquire: «N ya sonó y el hash no llegó a N» significa de verdad un hueco. `BitPerfectVerifier`
    compara cada ~5 s y al final; MISMATCH es definitivo. Además, en FLAC, `FlacMd5Check` compara el MD5 de
    STREAMINFO con el PCM decodificado, solo si la pista se escuchó entera desde el principio (si no, sin veredicto).
86. **Gapless real en el controlador propio.** `GaplessTrim` aplica el retardo y el relleno del codificador
    (equivalente a `TrimmingAudioProcessor` de Media3, que en la ruta de alta resolución no se aplica) con
    aceptación parcial del anillo; probado con 200 troceos aleatorios. Pistas consecutivas del mismo formato
    continúan la misma sesión USB sin vaciar ni cerrar; una discontinuidad real (> 200 ms, la tolerancia de
    `DefaultAudioSink`) vacía el re-muestreador y reancla la posición.
87. **Re-muestreo de Ondara en el controlador propio** (`ResamplingIsoStream`). Si el DAC rechaza la frecuencia
    (UAC1: frecuencias declaradas; UAC2: `GET_RANGE` siguiendo los Clock Selector), se abre a `bestRate` con 24
    bits (o 16), libsoxr VHQ + limitador + TPDF. La posición se informa en fotogramas **de la fuente** (la del DAC
    escalada por el cociente) y no llega al total hasta que suenan las colas del SRC: si no, la pista acababa antes
    de tiempo. La ruta pasa a PROCESSED con `LossReason.RATE_UNSUPPORTED` y la etiqueta lo dice («re-muestreado
    por Ondara · 44,1 → 88,2 kHz / 24 bits»). Bloques de 1024 fotogramas; sin asignaciones tras construirse.
88. **El controlador propio es la ruta USB por defecto** (`autoUseDriver = true`); el mezclador bit-perfect de
    Android 14 (decisión 78) queda como opción (`useAndroidBitPerfectMixer`). Motivo: el propio verifica por hash,
    hace gapless, controla el volumen del DAC en dB y funciona desde Android 8; el mezclador de Android no se
    puede verificar desde la app y recrea el `AudioTrack` en cada cambio de formato. Sin permiso USB o si el DAC
    falla al abrir, se vuelve a `AudioTrack` y la ruta lo dice.
89. **Volumen del DAC** (`DacVolumeController`, `DacVolumePlayer`). Feature Unit en dB con arranque seguro
    (no se sube nunca al conectar), coalescencia de órdenes, offset de preamp por hardware y recuerdo por DAC. Las
    teclas de volumen del sistema llegan por la MediaSession como volumen remoto absoluto (`VolumeProviderCompat`).
90. **Ruta de la señal honesta.** El sink USB publica `UsbRouteInfo` (códec, formato de la fuente, decisión,
    transporte HS/FS y sincronía) y `AudioRouteMonitor.signalPath` la combina con el volumen confirmado por el DAC
    y el estado de verificación. Nada se infiere que el sink no haga.
91. **Salidas internas (altavoz, cable, Bluetooth)** (`InternalOutputs`, `InternalOutputRoute`, `CleanDspStage`).
    Solo se alcanzan a través de Android: lo que Ondara controla es que, si hay que re-muestrear, lo haga **una vez**
    su SRC hacia la frecuencia del mezclador (`PROPERTY_OUTPUT_SAMPLE_RATE`) o del enlace Bluetooth (solo si el
    dispositivo declara una única frecuencia; si no, no se fuerza un SRC que Android repetiría), con limitador y
    salida float sin dither. Con todo neutro no se arma nada (bypass real). DIRECTO solo si
    `getDirectPlaybackSupport` (API 33+) o `isDirectPlaybackSupported` (29–32) lo confirman para el formato que se
    entrega. Bluetooth nunca es directo ni bit a bit; el códec BT no tiene API pública sin permisos de sistema →
    «Códec gestionado por el sistema». **Por qué una etapa delante del sink y no un `AudioProcessor`**: en Media3
    1.11, con salida float y entrada de alta resolución, `DefaultAudioSink` no aplica procesadores propios, y en la
    ruta entera todo pasa antes por `ToInt16PcmAudioProcessor` (comprobado en el bytecode). La etapa hace su propio
    recorte gapless y, entre pistas, vacía las colas del SRC hacia el sink antes de reconfigurar. Límites: con EQ o
    «saltar silencios» sigue la ruta de v5 (EQ en 16 bits y mezclador de Android) y la ruta lo dice; un cambio de
    salida a mitad de pista no se re-decide hasta la siguiente pista; AAudio exclusivo no está implementado.
92. **Cambio de formato y seek sin soltar el DAC** (`UsbDirectSession.retune`). Otra frecuencia o profundidad:
    se detiene el flujo, alt 0, ajuste nuevo de la misma interfaz, reloj, espera del quirk y flujo nuevo, sin
    cerrar la conexión ni liberar interfaces (se ahorra abrir, reclamar y releer descriptores). Seek: `flush` del
    motor (posición y hash se reinician en el hilo USB con una generación nueva) y la misma sesión. El DAC se
    suelta solo al pasar a Android, al reiniciar o al liberar el reproductor. Si el reajuste falla, el USB se
    libera una vez y se reabre desde cero. El hueco del cambio **no está medido** (sin DAC).
93. **DSD** (`DsdExtractor`, `DsdToPcm`). DSF y DFF (sin DST) se extraen como DoP v1.1 (24 bits a DSD/16,
    marcadores 0x05/0xFA, orden de bits de DSF corregido) con un `DopMarker` en `Format.metadata`, que Media3
    conserva hasta el sink: **una pista DoP nunca suena como PCM**. El controlador propio la lleva bit a bit (nunca
    la re-muestrea ni le aplica frecuencia fija); con «DSD → PCM» en los ajustes, o si el DAC no admite 24 bits a
    la frecuencia DoP, pasa a la ruta de Android, que la convierte en C++: FIR por tablas ÷8, medias bandas ÷2 y
    FIR Kaiser de 301 tomas → 88,2 kHz (≥ 100,9 dB de rechazo desde 24 kHz, medido), encadenado con el único SRC
    de Ondara si el mezclador va a otra frecuencia. El 0 dB SACD sale a −6 dBFS (sin recorte posible). DSD nativo
    (formato RAW de UAC2) no está implementado: se usa DoP. Un DAC sin decodificador DoP reproduciría ruido:
    por eso existe el modo «Convertir a PCM» por DAC.
94. **Pantalla «Motor de audio» y panel «Ruta de la señal»** (`AudioEngineScreen`, `AudioEnginePresentation`;
    Ajustes → Motor de audio, y desde «Información de audio» del reproductor). Configuración por salida (cada DAC
    por VID:PID y serie, altavoz, cable, cada Bluetooth): modo, volumen, preamp (−20…+12 dB, techo del limitador
    −3…−0,1 dBTP), ReplayGain, SRC, frecuencia fija, dither, DSD y el avanzado del DAC. La ruta solo muestra lo que
    publican la ruta y el controlador: «Bit-perfect verificado» exige el hash VERIFIED; la etapa donde se pierde
    el bit a bit lleva su motivo. **UI honesta**: lo que se guarda pero esta versión no aplica lo dice en la propia
    pantalla (`PendingNotes`): ReplayGain, URB en vuelo/duración, volumen Software HQ/Fijo y preamp digital con el
    controlador propio, y que en el DAC «Directo automático»/«Procesado HQ» no procesan salvo SRC. Sí se aplican:
    el búfer USB (acotado por el quirk), el modo «Sistema» del DAC (no se abre el controlador propio) y el preamp
    por hardware del DAC (`DacVolumeController.setOffset`, recortado a su máximo: conserva el bit a bit). Pantalla
    hecha por Codex (gpt-6.2-sol); avisos, cableado y simplificación por Claude. 6 capturas Roborazzi (claro/oscuro).
95. **Una sola app de prueba, tan fluida como release, y velo del modo Cine sin niebla en claro** (petición del
    usuario). El tipo de compilación `fluido` desaparece: sus ajustes pasan a `debug`, que sigue siendo
    `app.ondara.debug` con la clave de debug pero **ya no es depurable** (se aplica el perfil base y Compose no paga
    el coste de depuración). `-Pondara.debuggable=true` lo vuelve depurable para conectar el depurador. Como
    `BuildConfig.DEBUG` ya no distingue el APK de prueba, la búsqueda de actualizaciones usa
    `BuildConfig.CHECK_UPDATES` (solo release). Los diagnósticos de Ajustes (rendimiento) y Salida USB siguen
    atados a `FLAG_DEBUGGABLE`, así que el APK de prueba no los muestra (el usuario no los quiere). En los temas
    claros, `CinematicScrim` era un velo blanco al 40‑90 % sobre todo el clip o la portada; ahora es una franja
    fina bajo la barra de estado (55 % → 0 al 17 % del alto) y el fondo de los controles (desde el 56 %, 36 % en
    pantallas bajas, hasta el 92 %). El encabezado se lee con un halo blanco en el texto (`headerStyle`), no
    blanqueando la imagen. El oscuro no cambia.

## Decisiones v8 (estilo Mochy)

96. En AUTO, una sonda de desenfoque con más del 20 % de fotogramas con tirón limita el arranque a LIGHT.
    FULL usa blur en GPU desde Android 12. LIGHT y Android anteriores usan Dual-Kawase sobre portadas de
    hasta 64 px. MINIMAL y «Desactivar desenfoque» usan los colores de la portada.
97. Los presupuestos de caché de Coil son 25 %, 15 % y 8 % del heap para FULL, LIGHT y MINIMAL.
    MINIMAL requiere activar expresamente el vídeo de fondo y evita precargar clips.
98. Metas en teléfono físico: arranque en frío hasta el primer fotograma < 1 s en gama alta y < 2 s en
    gama baja; fotogramas lentos < 5 % y < 10 % respectivamente; cero fotogramas congelados (> 700 ms).
    Se medirán con StartupTimingMetric y FrameTimingMetric de `:benchmark` y JankStats durante la interacción.
    Son objetivos pendientes de medir: este equipo no tiene adb. Recoger el perfil de arranque por separado
    del recorrido de navegación y reemplazar las reglas manuales con las del dispositivo.
99. Kotlin 2.4 mantiene strong skipping por defecto. `-Pondara.composeReports=true` escribe informes y métricas
    en el directorio de compilación de cada módulo Compose. R8 sigue desactivado por defecto en release;
    `-Pondara.minify=true` permite probar el modo completo (predeterminado de AGP 9) en el teléfono.
100. Reproductor Cupertino: velo adaptativo sobre la portada (20 %, hasta 72 % con portadas claras) en lugar de
    atenuarla al 40 %; glifos blancos sin cuadro de acento. `CupertinoPlayerContrastTest` exige ≥ 4.5:1.
101. Descargas: ante 403/410 se vuelve a resolver la URL y se reanuda por rangos; la longitud final se
    verifica; estados PAUSED y NO_SPACE. Auditoría en `docs/bugs/DESCARGAS_v8.md`.
102. Onboarding v8 (`onboardingVersion = ONBOARDING_V8`): perfil con tarjeta de identidad, sonda de desenfoque
    durante la tarjeta (propone desactivarlo si da lento y guarda el % medido), importación y «Todo listo».
    Quien ya hizo el onboarding anterior ve solo «Bienvenido de nuevo».
103. La interfaz de Mochy se activa con `ThemeSpec.mochyChrome` (solo `ondara.json`); los temas personalizados
    (`custom`) y los demás temas conservan la interfaz clásica, que sigue teniendo sus tests.
104. Tema Ondara: pestañas Inicio, Buscar, Biblioteca y Ondara (hub con laboratorio de audio y ajustes rápidos).
    Novedades y Radio pasan a secciones de Inicio con acceso a su pantalla (y al menú de cuenta).
105. Reproductor `PlayerLayout.MOCHY` («Ondara»), predeterminado del tema Ondara; sus gestos están en
    `docs/agentes/v8-tema-reproductor-inventario.md` y son la base del tutorial interactivo.
106. Búsqueda del tema Ondara: chips Todo/Música/Artista/Video/Álbum/Playlist, «Resultados principales» con una
    tarjeta y «Coincidencias exactas». `SearchFilter.VIDEOS` va al final del enum.
107. Inicio del tema Ondara: héroe al 60 % con lo que suena o «Continuar»; en modo claro el texto del héroe usa
    el color del tema (la referencia solo existe en oscuro). Pendiente: collages 2×2 de listas de la comunidad
    (faltan las portadas de sus canciones).
108. Tutorial interactivo: tres páginas (portada: mantener y deslizar; letra: abrir y cerrar; chevrón y códec) que
    se completan con el reproductor `MOCHY` real, escalado dentro de un marco de teléfono con canciones de
    demostración generadas (no se usan las imágenes del tutorial de Mochy). Las tareas se detectan con los eventos
    del reproductor y su panel abierto (`onPanel`). Se abre desde el onboarding y desde Ajustes → «Ver tutorial»,
    junto a «Acerca de Ondara», para no desplazar el resto de Ajustes.


## Laboratorio de audio v8: equivalencias

Referencia de Mochy Music en `fda4661`. Las filas «parte 2» se revisaron contra lo que entregó la tarea de salida (merge af8191f). El [inventario por archivo](docs/agentes/v8-audio-lab-inventario.md) identifica los recursos y los componentes correspondientes.

| Opción de Mochy | Qué hace | Equivalente en Ondara | Estado |
|---|---|---|---|
| Laboratorio | Abre el ecualizador, los efectos, la calidad, las transiciones y la salida | Laboratorio de audio desde el hub y el reproductor | nueva |
| Visualizador y abanico | Muestra las bandas de frecuencia y los efectos activos | Cabecera del laboratorio y de efectos, estática en MINIMAL | nueva |
| EQ y perfil por salida | Edita bandas y recupera curvas | Ecualizador simple, gráfico y paramétrico con perfil por dispositivo | ya existía, se mejora |
| Presets de EQ | Crear, aplicar, renombrar o eliminar una curva | Presets del ecualizador | ya existía, se mejora |
| Presets de toda la cadena FX | Guardar y editar todos los efectos con un nombre | Los presets rápidos solo cambian los controles de su tarjeta | excluida · No hay almacenamiento de cadenas nombradas en esta entrega |
| Velocidad | Pasos de 0,05 y deslizador logarítmico de 0,1× a 8× | Velocidad y tono | nueva |
| Preservar tono, semitonos y restablecer | Independiza el tono del tempo, de −12 a +12 semitonos | Parámetros Sonic/Media3 | nueva |
| Normal, lento, lento con sala, acelerado y multiplicadores | Cambia tempo, seguimiento del tono y sala | Presets de velocidad | nueva |
| Reverberación | Mezcla, tamaño, amortiguación, húmedo/seco, amplitud, retardo y corte bajo | Sala con ocho presets Freeverb | nueva |
| Audio 8D | Panorámica giratoria con velocidad, profundidad y ambiente; tres presets | Órbita estéreo | nueva |
| Loudness | Realce y compresión enlazada, cuatro presets | Sonoridad, además del loudness tonal del ecualizador | nueva |
| Curva de volumen | Potencia, tres formas, límite y gráfico del nivel | Volumen exponencial | nueva |
| Normalizar, ReplayGain pista/álbum y preamp | Iguala sonoridad entre canciones | Normalización de Ondara; los modos ReplayGain no forman parte de la tarjeta Sonoridad | ya existía, se mejora |
| Audio espacial y mono (parte 2) | Crossfeed, ángulo de altavoces, sombra de cabeza y escucha mono | Ondara Spatial, crossfeed y amplitud; la sombra de cabeza vive en el escenario 3D | ya existía, se mejora |
| Surround/Atmos (parte 2) | Decodificación y espacializador de auriculares | «Audio espacial de Android» y «Decodificadores del dispositivo» (E-AC3 JOC, AC-4): solo informativo, Disponible / No disponible | nueva |
| AutoEQ (parte 2) | Busca y aplica corrección de auriculares | Pantalla AutoEQ con búsqueda de modelo sobre los datos AutoEq existentes (MIT) | ya existía, se mejora |
| Calidades (parte 2) | Elige streaming y descarga por red/proveedor | Calidad Wi-Fi, móvil y descarga | ya existía, se mejora |
| Orden de proveedores (parte 2) | Prioriza fuentes disponibles | Orden de YouTube Music, archivos locales y servidores propios (`audioProviderOrder`); el resolvedor conserva el respaldo | nueva |
| Apple Music, Monochrome y JioSaavn | Activación, cuenta y niveles de esos módulos | Sin proveedor equivalente | excluida · fuentes de pago o sin licencia autorizada |
| Transiciones (parte 2) | Desactivado, automático, manual y Crossmix | Automático a cinco segundos, fundidos manuales y Sin fundido en Transiciones | ya existía, se mejora |
| AudioPass (parte 2) | Identifica salida, DAC, firmware, potencia, codec, calidad y formato real | AudioPass sobre el motor v7: salida, DAC USB, bit a bit y códec Bluetooth negociado (Android 13+, permiso BLUETOOTH_CONNECT) | ya existía, se mejora |
| AudioPass USB (parte 2) | Permiso, driver, volumen fijo o del DAC, remuestreo y passthrough | Controles USB y modo exclusivo v7 | ya existía, se mejora |
| Modos y bloqueos (parte 2) | Frecuencia de canción, bit-perfect, directo y exclusivo; suspende/restaura procesadores incompatibles | Diagnóstico del motor y política de ruta limpia | ya existía, se mejora |
| Escenario (parte 2) | Posiciona fuentes y oyente en tres ejes; orientación, mezcla, solo y mute | Escenario 3D: una fuente estéreo en tres ejes (retardo interaural y sombra de cabeza) | nueva |
| Sala del escenario (parte 2) | Material, tamaño, cantidad, perfil, salida y nivel por dispositivo | La sala la da la tarjeta Reverberación del laboratorio | excluida · se evita duplicar la reverberación |
| Mezclador (parte 2) | Buses, paneo, solo, mute, envíos y canales de entrada | Canales con fuente PCM, balance, solo, mute y envíos posfader al Maestro u otro canal | nueva |
| Medición (parte 2) | Picos reales, LUFS momentáneo, corto, integrado y rango | Picos estéreo posfader y sonoridad BS.1770-4 / EBU R128 en el Maestro | nueva |
| Cadena del bus (parte 2) | Añade, edita, mueve y elimina efectos; ajusta controles y decaimiento | Efectos de Ondara por canal y Maestro, reordenables y con bypass | nueva |
| Scripts y mezclas (parte 2) | Editor, diagnóstico, importación y guardado de programas y presets | Preajustes con DataStore | parcial · scripts y módulos externos excluidos |
109. El tema Ondara pasa a negro (petición del usuario, 2026-12-03): fondo `#000000`, superficies `#1C1C1E` y
    `#2C2C2E`, texto `#F5F5F7`, acento coral sin cambios y fondo sólido en vez del mesh gradient, para que la
    portada no tiña el negro. El modo claro no cambia.
110. **Identidad visual «Espira» y lenguaje de movimiento por tema** (0.3.17, 2026-12-17) — *Claude + Codex
    (gpt-6.3-astra, diseño y revisión)*. Marca «Espira» (una «O» que se enrolla como una cresta), generada desde
    `branding/scripts/build_brand.py` (SVG, vectores Android y `OndaraBrand` comparten trazado; `BrandAssetsTest` lo
    vigila). Ícono adaptativo con capa monocroma, variante debug ámbar «Ondara Pruebas», ícono de notificación y del
    reproductor (Media3, en `app`), widget, splash animado nativo en Android 12+ (sin librería) y logo en Inicio,
    onboarding, Acerca de y aviso de actualización. Movimiento: `MotionCharacter` y `signature` en `MotionTokens`
    (JSON de cada tema), `MotionPolicy`/`MotionBudget` según FULL/LIGHT/MINIMAL y movimiento reducido, indicación de
    toque, entrada escalonada, marcadores de carga y Me gusta por carácter, onda de progreso de Ondara y fondos que solo
    piden fotogramas mientras suena algo. Guía en `branding/BRAND.md` y `branding/motion/MOTION.md`.
111. **Ondara Flow sin repeticiones** (0.3.18, 2026-12-17) — *Claude + Codex (gpt-6.3-astra)*. `BuildFlowQueueUseCase`
    bloquea, además de la cola, las 150 canciones más recientes del historial y otras versiones de la misma canción
    (`Song.identityKey()` en `SongEquivalence.kt`: título sin decoración ni «feat» y artista principal). Si la radio
    queda por debajo de la mitad del límite prueba hasta dos semillas más y luego `mostPlayed` barajado. Solo con la
    cola vacía relaja el bloqueo y recupera historial más allá de las últimas 30, de la más antigua a la más reciente.
112. **Etapa v9: colas, personalización local, red adaptativa y temas** (0.3.19, 2026-12-18) — *Claude + Codex
    (gpt-6.3-astra)*. Recientes y Más escuchadas inician una cola de una canción (`playSelectedSong`); el aleatorio sortea
    el inicio con `QueueShuffler.firstIndex` y `MediaQueue` instala una sola permutación; `PendingPlayback` cancela cargas
    anteriores. Perfil de gustos local (`core/domain/taste`: `TasteProfileBuilder`, `RecommendationRanker` con MMR,
    `TasteRepositoryImpl`) sin cambios de esquema. Red adaptativa en `PlaybackNetwork.kt`. Cupertino sin `homeRandomHero`,
    rediseño de Cupertino y Spotify, Ajustes con buscador. Detalle en `docs/INFORME_v9.md` y `docs/v9/`.
113. **Fallos de reproducción: no cambiar la canción elegida y reintentar solo** (2026-12-27) — *Claude*.
    `PlayerControllerImpl` recuerda la aparición que eligió el usuario (`chosenItem`: tocarla, siguiente, anterior, saltar);
    si falla se queda con su mensaje y nunca se cambia sola por otra. Solo salta la que llegó por avance automático.
    `PlaybackErrors.decide` concentra la política; un fallo no definitivo se reintenta solo desde cero (`RetryBudget`:
    1,5 s y 4 s, con «Cargando…») y sin conexión espera a que vuelva la red. «Toca reproducir» olvida el enlace que falló
    (`PlayerFactory.forget`). NewPipe repite la extracción ante el aviso antibot o el «no disponible» genérico y traduce
    sus rechazos a `StreamAccessException` (edad, región, retirada = definitivos; antibot = pasajero). Al cambiar de red
    se vacía la caché de enlaces (`PlaybackNetwork.onChanged`): YouTube los firma para la IP que los pidió.
    `LivePlaybackTest` (app, `ONDARA_LIVE=1`) prueba el controlador real con ExoPlayer contra YouTube.
114. **Portadas de servidores sin credenciales** (2026-12-27) — *Claude*. Subsonic firma cada URL con `u`, `t`, `s` o
    `p=enc:`; antes esa URL se guardaba en Room y salía en el backup. Ahora se guarda `ondara-cover://<proveedor>/<id>`
    (`ArtworkRef`) y se firma solo al descargar: Coil (`ServerArtworkFetcher`, la referencia es la clave de caché),
    notificación y reloj (`CoverBitmapLoader`), portadas de descargas (`DownloadWorker.saveExtras`). La paleta, los mixes
    y la UI usan Coil. `ArtworkSecretsCleanup` reescribe una vez (sin borrar filas) canciones, listas, `page_cache`,
    fijados, guardados y recientes; el backup se limpia al exportar e importar. `ServerRepository.awaitLoaded` evita
    firmar antes de leer `servers.json`. El árbol de Android Auto lleva la referencia (sin firmar): falta comprobar en un
    coche si muestra esas portadas.
115. **Servidores `http://`** (2026-12-27) — *Claude*. Sin `networkSecurityConfig`, Android bloqueaba todo HTTP y los
    Navidrome/Jellyfin de casa no conectaban. `res/xml/network_security_config.xml` permite HTTP en la base (no admite
    rangos de IP) y lo prohíbe para YouTube, Google, Spotify, GitHub, letras y canvas. `CleartextPolicy` (core:network)
    compensa en OkHttp: HTTP solo hacia los hosts de servidores, extensiones y la extensión de audio que configuró el
    usuario, comprobado en la petición y en cada salto de redirección. Guardar un `http://` pide confirmación; el
    `p=enc:` por HTTP necesita un segundo aviso (`ServerConfig.plainPasswordOverHttp`). Los WebView de inicio de sesión
    rechazan navegar a `http://`.
116. **Descargas con la app cerrada** (2026-12-27) — *Claude*. Android 12+ niega el servicio en primer plano desde
    segundo plano (`ForegroundServiceStartNotAllowedException`) y Android 15+ además limita `dataSync` a unas 6 h al día;
    `setForeground` lanzaba y la pista quedaba en reintento. `DownloadWorker.showProgress` captura solo ese rechazo y
    sigue sin notificación; cualquier otro error se propaga. Si el sistema detiene el trabajo, la pista vuelve a QUEUED
    y WorkManager la reanuda desde los bytes guardados (Range). `work-testing` es solo dependencia de pruebas.
117. **Backup v2 y restauración todo o nada** (2026-12-27) — *Claude*. Antes se escribía tabla a tabla sin transacción:
    un fallo a mitad dejaba la biblioteca a medias, y se restauraban la ruta de la foto y las mediciones del otro
    teléfono. Ahora `BackupRepositoryImpl` (`Backup.kt`) valida el archivo entero (versión, ids, JSON guardados, temas)
    antes de tocar nada, escribe Room en un solo `withTransaction` y solo después aplica ajustes y temas. v2 añade
    origen/id remoto/portada/autor de playlists, fijados, guardados (álbumes y artistas), `TasteFeedback` y temas propios
    (`CustomThemeArchive`, implementado en la app). Se siguen leyendo v1; si una playlist ya existe, manda su origen.
    Nunca viajan cookie, ruta de la foto, portadas `file://` ni `perfLastTier`. Cifrado `ONDARA2` con 600 000
    iteraciones PBKDF2; `ONDARA1` se sigue abriendo.
118. **La cola sobrevive a reinicios** (2026-12-27) — *Claude*. Room v6 (AutoMigration 5 → 6, solo tablas nuevas
    `queue_items` y `queue_state`) guarda canciones en orden físico (JSON de `Song`, sin enlaces de audio), índice,
    posición, repetición, Aleatorio con su orden previo y contexto. `QueueSaver` guarda la cola al cambiar (agrupada en
    500 ms), la posición al pausar, al buscar y cada 10 s sonando; no guarda nada hasta terminar la restauración, para no
    borrar la cola con el reproductor aún vacío. Al arrancar se restaura **en pausa** y sin preparar (no cuenta como
    escucha). `onPlaybackResumption` y el `MediaButtonReceiver` de Media3 permiten reanudar con la app cerrada.
    `PlayerControllerImpl` lleva `@Suppress("LargeClass")`: partirlo queda pendiente.
119. **`SecretStore` no pierde sesiones** (2026-12-27) — *Claude*. Antes cualquier fallo al leer dejaba un mapa vacío
    en memoria que la siguiente escritura guardaba encima, y si faltaba la clave se creaba otra (el archivo quedaba
    ilegible para siempre); los errores al guardar se ignoraban. Ahora (`SecretStore.kt`) se distingue sin archivo /
    fallo pasajero (no se cachea ni se escribe; `SecretRead.Unavailable`, las escrituras lanzan
    `SecretStoreException`) / archivo dañado o sin clave (se aparta como `vault-danado-<fecha>.bin` y
    `AccountsState.sessionsLost` pide volver a entrar). Nunca se crea una clave con un archivo cifrado presente.
    `AccountStore` reintenta la lectura y no escribe si no pudo leer.
120. **Solo cuentan escuchas reales** (2026-12-27) — *Claude*. El historial (y con él estadísticas y perfil de gustos)
    se anotaba al empezar cada canción, así que los saltos rápidos contaban. `ListenTracker` anota la escucha tras 30 s
    sonando o la mitad de la canción, lo que llegue antes, midiendo tiempo real de reproducción (buscar, cargar o pausar
    no suman). Cada aparición empieza de cero: repetir una y el fundido automático cuentan otra vez. «Escuchado
    recientemente» se sigue actualizando al empezar (`recordOpened`).
121. **R8 preparado, pero apagado** (2026-12-27) — *Claude*. `-Pondara.minify=true` compila: solo faltaba
    `-dontwarn jdk.dynalink.**` (el optimizador de Rhino, que en Android no se usa). Se añadieron reglas para conservar
    los nombres de los métodos `native` (JNI los busca por nombre) y el decodificador FFmpeg de Jellyfin. Medido con
    AGP 9.5.1: APK release 30,4 MB sin R8 y 18,1 MB con R8 (dex 47,2 MB → 9,8 MB). La publicación guarda
    `mapping.txt` como artefacto. Sigue apagado por defecto hasta probarlo en un teléfono (búsqueda y reproducción con
    NewPipe, DSP/DSD, USB, FFmpeg, copias de seguridad, inicio de sesión y descargas).
122. **La cola guardada se restaura al abrir la app** (2026-12-27) — *Claude*. Probado en un TECNO Spark 30C (Android 14):
    tras forzar el cierre, la cola no volvía porque el reproductor (y con él la restauración) solo se creaba al pulsar
    reproducir. El controlador ahora lo crea al arrancar si `QueueStore.hasSaved()` (O(1)); sin cola guardada sigue
    siendo perezoso. En el mismo teléfono: reproducción, siguiente, saltar casi al final y pasar a la siguiente,
    reanudar con el botón multimedia con la app cerrada, descarga tras cerrar desde Recientes e historial con umbral.

## Decisiones TV (fase 1: base, 2026-12-27)

Ondara TV es otra app (`app.ondara.tv`) con la misma versión y la misma clave de firma que el teléfono. Reutiliza
reproductor, catálogo, resolvedor, tema y gobernador; no duplica nada de eso. Vega OS (Fire TV nuevo) no es Android y
queda fuera.

123. **`:tv` no depende de `:app`** — *Claude*. El grafo de Hilt de la TV se arma con los módulos `core`, `source` y
    `playback`. Quita del manifiesto fusionado el widget, los metadatos de Android Auto y el inicializador de WorkManager
    (usa `HiltWorkerFactory`). No incluye el driver USB (`libondara_usbdriver` no entra en el APK): en TV no hay DAC.
    `PlaybackService` abre la actividad con `getLeanbackLaunchIntentForPackage` si no hay lanzador normal.
124. **Perfil de rendimiento propio de TV** (`TvPerformance.kt`, puro) — *Claude*. No cambia el del teléfono:
    `GovernorPolicy` recibe un `TierStart` inyectable (por defecto `initialTier`, igual que antes). Niveles de TV según
    la RAM *nominal* (la que se anuncia; `totalMem` informa menos): FULL ≥ 2,7 GB y prueba sin tirones; LIGHT
    1,4–2,7 GB o prueba con tirones leves (> 8 %) o sin medir; MINIMAL < 1,4 GB, `lowRam` o prueba > 20 %. Tras una
    sesión estable (< 5 %) prueba un nivel más en la siguiente, nunca dentro de la misma. En Automático baja tras
    ventanas de tirones repetidas (las mismas reglas del gobernador común). `UserSettings.tvVisualMode` guarda
    Automático/Alto/Medio/Bajo; el resto de campos de rendimiento se reutilizan porque la TV tiene sus propios datos.
125. **Prueba oculta del primer arranque** (`TvIntro.kt`) — *Claude*. 2,4 s con desenfoque (API 31+), degradado en
    movimiento y tarjetas escalando mientras se lee «Preparando la app para este televisor». Mide fotogramas lentos y
    guarda el porcentaje en `blurProbeJankPercent`. Sin medir, el nivel no pasa de LIGHT.
126. **Efectos por nivel** (`tvEffects`) — *Claude*. FULL: fondo animado, desenfoque, brillo del foco y clips de fondo.
    LIGHT: degradado fijo teñido por la portada, escala y opacidad. MINIMAL: fondo sólido, borde y escala, foco en
    120 ms. Con vídeo a pantalla completa todo se apaga; con «reducir animaciones» no hay movimiento continuo y las
    duraciones son 0. El audio nunca cambia. Caché de portadas en memoria: 20 / 12 / 7 % de la app.
127. **Foco** (`TvFocus.kt`, `TvRow.kt`, `TvSidebar.kt`) — *Claude*. Escala 1,06 en `graphicsLayer`, borde de 3 dp y
    brillo con anillos dibujados (sin desenfoque). `TvFocusMemory` recuerda el último elemento por pantalla y fila;
    `focusRestorer` lo devuelve al volver. **Hallazgo**: redirigir con `requestFocus` dentro de
    `focusProperties.onEnter` funciona al pedir foco pero no al moverlo con la cruceta (`moveFocus`), así que
    barra → contenido (Derecha) e Izquierda/Derecha dentro de una fila se resuelven a mano, por índice; Izquierda en el
    primer elemento llega a la barra. Si dos fotogramas seguidos no hay nada enfocado, el foco vuelve a la entrada de la
    pantalla o a la barra. Mantener una flecha avanza como mucho un paso cada 70 ms (`KeyRepeatThrottle`) y las filas desplazan con
    un pivote fijo (`TvPivotSpec`); las columnas solo desplazan si el elemento quedaría oculto.
128. **Atrás** — *Claude*. Contenido → barra lateral; en la barra fuera de Inicio → Inicio; en Inicio → salir. Si suena
    música, pregunta («Seguir escuchando», «Detener y salir», «Cancelar»): la música nunca se corta sin avisar.
    Botones multimedia: solo cuenta la primera pulsación (mantener Siguiente no salta veinte canciones).
129. **Medidas de TV** (`TvTheme.kt`) — *Claude*. Márgenes seguros 48 × 27 dp; texto ≥ 18 sp y secundario ≥ 14 sp
    (comprobado en `TvLogicTest`); barra de 112 dp que se abre a 288 dp con etiquetas sobre el contenido (fondo opaco,
    sin desplazar la pantalla). Las capturas se generan con Robolectric a 1920 × 1080 en los tres niveles.
130. **APK** — *Claude*. 32 y 64 bits; todas las `.so` con segmentos LOAD alineados a 16 KB y `zipalign -P 16`
    (`tv/check-native.sh`). Banner 320 × 180 generado desde `branding/tv/ondara-tv-banner.svg`
    (`branding/scripts/build_tv.py`). Leanback obligatorio y táctil, micrófono, cámara, etc. opcionales. Sin servicios
    de Google (Fire TV). El `dispatchKeyEvent` de `TvActivity` lleva `@SuppressLint("RestrictedApi")`: es un falso
    positivo de androidx.core sobre un método público de `Activity`.
131. **Pendiente tras la fase 1** — Buscar, Videos y Biblioteca muestran «llega en la próxima versión» (fases 2 y 3).
    Ya están el actualizador propio (`Ondara-TV-<versión>.apk` + SHA-256, punto 136) y un reproductor de música básico
    («Reproduciendo», punto 135); faltan la letra y la cola completa en ese reproductor, el reproductor de vídeo
    (fase 3), la conexión con el teléfono (fase 4: `:core:connect`, `:connect`, `:feature:connect`,
    `docs/connect/PROTOCOLO.md`), la pantalla de bienvenida con QR, Baseline Profile y macrobenchmarks de `:tv`, y la
    fluidez en cajas débiles (punto 137).

## Decisiones TV (primeras pruebas en un televisor, 2026-12-28)

Todo lo de esta sección se comprobó en un aparato real salvo que se diga lo contrario.

132. **Primer televisor real: dos cajas TX8** — *Claude*. `Build` dice «Amlogic TX8», pero son Allwinner H616
    (`sun50iw9p1`, Mali-G31, 4 núcleos a 1,34 GHz) con Android 10 / API 29, solo 32 bits (armeabi-v7a), 2 GB con
    `low_ram` y 1280 × 720 a 160 dpi. Sus ajustes no tienen depuración inalámbrica, pero con «Depuración por USB»
    activada aceptan `adb connect <ip>:5555`. `screencap` devuelve todo blanco cuando la pantalla de la caja duerme
    (`dumpsys power` → `mWakefulness=Asleep`): no es un fallo de la app.
133. **Fallo al reproducir en Android 8–12 (también en el teléfono)** — *Claude*. NewPipe Extractor llama a
    `URLDecoder.decode(String, Charset)` (API 33+): `NoSuchMethodError` en `NewPipeStrategy` en el hilo
    `ExoPlayer:Playback`, y la app se cerraba en cuanto se resolvía una canción. Arreglo: el desugaring de la biblioteca
    estándar usa ahora `desugar_jdk_libs_nio` (la misma 2.1.5) en `gradle/libs.versions.toml`. Lint no ve llamadas
    dentro de bibliotecas: solo un aparato real con Android antiguo lo detecta. El teléfono solo se había probado en
    Android 14.
134. **Lienzo fijo de 960 dp** — *Claude*. Algunos televisores declaran 160 dpi a 720p (1280 dp de ancho) y todo se
    veía a 2/3 del tamaño. `TvTheme` provee una `LocalDensity` con la que la pantalla mide siempre 960 dp de ancho
    (`tvCanvasDensity`, comprobado en `TvLogicTest`) y conserva la escala de fuente del usuario; `TvDialog` la vuelve a
    proveer porque la ventana del `Dialog` trae la densidad del sistema.
135. **«Reproduciendo»** (`tv/.../player/TvNowPlaying.kt`) — *Claude*. Muchos mandos (el de la TX8 incluido) no tienen
    teclas multimedia: al poner una canción no había respuesta visible ni forma de pausar. Nueva entrada de la barra,
    visible solo mientras hay cola (`TvRoutes.visible`): portada, título, artista, progreso (la posición se lee solo en
    la fase de dibujo de la barra), Anterior · Pausar · Siguiente (`TvIconButton`, con `contentDescription`) y «A
    continuación» con la cola (OK salta a esa canción y el foco vuelve a Pausar porque la tarjeta sale de la fila).
    Reproducir desde una tarjeta la abre (`TvPlayActions.started` emite el `uptimeMillis` de la petición); si el
    usuario pulsó cualquier tecla desde entonces (lista o artista lentos), no le roba la pantalla. Sin cola, vuelve a
    Inicio.
136. **Actualizaciones de la TV** — *Claude*. La lógica de `app/.../AppUpdates.kt` pasa al módulo nuevo `:core:update`
    (`Releases.kt`, `UpdateClient.kt`), común a teléfono y TV. El teléfono no cambia (sigue buscando
    `Ondara-<versión>.apk`); la TV busca `Ondara-TV-<versión>.apk` en la misma release de GitHub (`ApkFlavor`),
    comprobado contra `SHA256SUMS.txt`, y Android verifica la firma (la misma clave que el teléfono). `TvUpdates`
    (máquina de estados única) consulta una vez al arrancar solo en la compilación publicada
    (`BuildConfig.CHECK_UPDATES`, falso en debug y benchmark, que usan otra clave) y a mano desde Ajustes ›
    Actualización. Los diálogos ofrecen, descargan con %, piden el permiso de «instalar apps desconocidas» (si falta la
    pantalla por app, cosa común en televisores, abre Seguridad y luego Ajustes; la TX8 tiene `ExternalSourcesActivity`)
    y lanzan el instalador por el FileProvider `<paquete>.share` (`res/xml/update_paths.xml`, solo `cache/updates/`). El
    progreso se actualiza con compare-and-set para que una lectura que termina tras «Cancelar» no reabra el diálogo;
    solo corre una consulta a la vez; el diálogo recoge su propio estado para que cada 1 % no recomponga la raíz. El
    flujo de release compila `:tv:assembleRelease`, pasa `tv/check-native.sh` y lint de `:tv`, y publica
    `Ondara-TV-<versión>.apk` junto al APK del teléfono con ambos hashes en `SHA256SUMS.txt`. En la TX8 la consulta
    manual contra las releases reales responde «al día» (0.3.25 aún no tiene APK de TV).
137. **Medido en la TX8** (release, `speed-profile` al instalar) — *Claude*. Arranque en frío 3,1–5,1 s (4,6–5,1 s en
    los primeros tras instalar; no cumple el objetivo de < 3 s). Con «Alto» forzado a mano la pantalla se redibuja sin
    parar (fondo animado) y el 85 % de los fotogramas fueron lentos (mediana 19 ms). «Automático» elige «Bajo» en esta
    caja y solo redibuja cuando algo se mueve (261 frente a 3055 fotogramas para la misma secuencia del mando), pero
    mover el foco aún da ~15–20 % de fotogramas lentos según gfxinfo (38 por hilo de UI lento, 38 por comandos de
    dibujo lentos y 61 plazos perdidos de 452) y 10 % según el JankStats de la app; las teclas inyectadas por adb
    inflan la «high input latency» de gfxinfo. No cumple < 5 % en esta caja: falta perfilar (desplazamiento de filas,
    composición de tarjetas, portadas).
138. **Barra lateral** — *Claude*. Abierta mide 288 dp y la píldora de foco 220 dp, para que quepa «Reproduciendo».
139. **«Reproduciendo» de cine** (`tv/.../player/`) — *Claude*. Rediseño completo: detrás, el vídeo oficial de la canción
    a pantalla completa o, sin vídeo, la portada muy desenfocada (64 px, más saturada); a la izquierda, abajo, la
    canción en grande, progreso fino y controles de cristal (Anterior · Pausar · Siguiente · Letra · Video); a la
    derecha, la letra sincronizada (`TvLyrics.kt`: línea activa a 28 sp, el resto se encoge con `graphicsLayer` sin
    volver a medir; sin sincronizar, se desplaza según posición/duración; esqueleto al buscar). La posición solo se lee
    en la barra y en `derivedStateOf`, así que un tic no recompone la pantalla.
140. **Vídeo de fondo** (`TvVideoBackground`) — *Claude*. Reutiliza el modo vídeo del teléfono (ExoPlayer silenciado
    sincronizado con el audio); `VideoModeController.setOfficialVideoSearch(true)` (método por defecto, el teléfono no lo
    llama) busca también el vídeo oficial de las canciones de audio con `findMusicVideo`; si no hay, queda la portada,
    sin aviso. Solo se pide con «Reproduciendo» visible y el ajuste `tvBackgroundVideo`; al salir se libera el
    reproductor (cajas de 2 GB). Altura máxima: la del hardware sin pasar de la pantalla (720p en la TX8). Un fallo
    (p. ej. 403 de un enlace caducado) se reintenta una vez y luego solo con la canción siguiente. Va en `Dispatchers.Main`
    y no `Main.immediate`: el controlador publica el estado antes de ejecutar sus efectos y reaccionar en línea dejaba la
    carga cancelada («Buscando video» para siempre). Superficie: `SurfaceView` (la compone el hardware; cada fotograma
    del vídeo no redibuja la interfaz), recorte «cover»; la portada desenfocada está encima y se desvanece con el primer
    fotograma. La barra lateral no lleva velo opaco en esta pantalla (sería una franja negra sobre el vídeo).
141. **Modo ambiente** — *Claude*. Con el vídeo visible, el foco en la pantalla y la lista arriba, a los 4 s sin teclas
    se apagan controles, estado, cola y barra lateral; el título se encoge al 62 % y baja a la esquina (solo capa); los
    velos bajan al 60 %. La primera tecla solo los devuelve y se consume (también su tecla soltada, para que Atrás no
    salga). Pedido por el usuario: «que cuando no se use el control los botones desaparezcan o se hagan más pequeños».
142. **Coste en la TX8** — *Claude*. Fondo y velos van en una capa fuera de pantalla (`StageBackdrop`, también el cartel
    de Inicio): se pintan una vez y cada fotograma copia una textura. Con eso, mover el foco entre los botones (16
    pulsaciones por adb, ya en caliente) pierde el plazo en ~33 % de los fotogramas sin vídeo y ~40 % con vídeo (mediana
    17–20 ms), frente a ~12 % en Inicio. En reposo con vídeo casi no hay fotogramas (2 por s del progreso). No cumple
    < 5 %; queda perfilar el hilo de render (texto y recortes redondeados son los sospechosos; la caja no expone
    `atrace`).

## Decisiones TV (fase 3: Videos, 2026-12-28)

Nada de esta sección se ha probado aún en un televisor: solo pruebas JVM y Robolectric (capturas y recorridos de foco).

151. **Pantalla Videos** (`tv/.../videos/`) — *Claude*. Cartel con un vídeo (su miniatura 16:9 nítida a la derecha,
    fundida con el fondo hacia la izquierda y hacia abajo en una capa fuera de pantalla; «Ver video») y filas de
    tarjetas 16:9 (`TvCardSize.Video`, 240 × 135 dp, tres por fila y algo de la cuarta) con la duración en una píldora
    (`TvCard(badge = …)`). Filas, en orden (`TvVideoRows.build`, pura): «Videos para ti» (los vídeos musicales sueltos
    del Inicio y de Novedades), las estanterías del catálogo que son vídeos en su mayoría (≥ 4 y ≥ la mitad; con el
    título que da YouTube Music: nuevos vídeos, tendencias…; como mucho 4), «Videos de tus artistas» y «En vivo y
    conciertos» (`livePerformances`). Un vídeo sale una sola vez (gana la primera fila), cada fila ≤ 20, ≤ 7 filas y una
    fila con menos de 3 no se muestra. Esqueletos al cargar; sin datos y sin red, «Sin conexión» con Reintentar; sin
    vídeos, un mensaje honesto con Actualizar. Los resultados de la búsqueda de vídeos sin tipo se marcan como
    `USER_VIDEO` (vienen del filtro Vídeos) y las pistas de audio se descartan.
152. **«Videos de tus artistas» con pocas peticiones** — *Claude*. Como mucho 4 artistas: los del historial de la TV
    (por su primer artista) y los guardados, que suman 3 escuchas (`favoriteArtists`). De cada uno se abre su página
    (`catalog.artist`, ya cacheada un día en Room) y se toman sus vídeos; si no tiene id de canal o no trae vídeos,
    `CatalogRepository.videos(nombre)` (nuevo, búsqueda con el filtro Vídeos cacheada un día; por defecto vacío, el
    teléfono no lo usa) filtrado a los que lo nombran. 4 por artista, intercalados. Solo se vuelve a pedir si cambia la
    lista de artistas; reabrir la pantalla lee de Room.
153. **Modo vídeo de «Reproduciendo»** — *Claude*. No hay reproductor nuevo: OK en un vídeo llama a
    `TvPlayActions.playVideos`, que pone la fila entera en la cola con `PlaybackContext("TvVideos", título de la fila)`
    y abre «Reproduciendo». Ese tipo de contexto (`PlayerState.watching`) es el modo vídeo: el vídeo se pide aunque el
    ajuste de vídeo de fondo esté apagado, la letra empieza oculta (y no se busca), los controles se apartan a los 2 s
    (no 4) y, sin letra, el modo ambiente quita también velos y título: queda solo el vídeo. Cualquier tecla los
    devuelve (y se consume, como antes). Letra y Video en este modo cambian solo la sesión, no los ajustes guardados
    (`stageSwitch`); poner otra cosa (Inicio, teléfono) cambia el contexto y el modo se apaga solo. Un vídeo musical se
    reproduce tal cual (`VideoModeControllerImpl` solo busca el oficial para canciones de audio) con el techo de calidad
    del gobernador (`videoMaxHeight`); la píldora dice «VIDEO» y no «VIDEO OFICIAL» si lo subió un usuario.

## Decisiones TV (fase 2: cuentas e Inicio personalizado, 2026-12-28)

Nada de esta sección se probó aún en un televisor: está comprobado con pruebas JVM y Robolectric (lógica, capturas en
los tres niveles y recorridos de foco), no con Google ni Spotify reales.

143. **Iniciar sesión en el televisor** (`tv/.../accounts/`) — *Claude*. La TV es otra app con su propia bóveda cifrada
    (Keystore): no se copia nada del teléfono (regla de seguridad) y el inicio de sesión se hace aquí, con la página
    oficial en un WebView a pantalla completa (`TvLoginDialog`, un `Dialog` propio que tapa la barra lateral). El
    WebView recibe el foco; la cruceta lo recorre con la navegación espacial que Chromium activa en aparatos sin
    pantalla táctil; OK abre el teclado del sistema; Atrás retrocede en la página y, si no hay historial, cierra.
    YouTube Music usa la misma URL y la misma detección que el teléfono (`SAPISID` al llegar a `music.youtube.com`) y
    `AccountRepository.addYouTubeAccount`. Spotify usa la cookie `sp_dc` al llegar a `open.spotify.com`
    (`connectSpotifyWithCookie`); **no** se ofrece PKCE: exige escribir con el control un Client ID propio de 32
    caracteres, dar de alta la cuenta en el panel de desarrollador y un redirect `ondara://` que solo registra `:app`.
    No se cambia el user-agent. Solo se navega por https (nada de `intent:`/`market:`), sin ventanas emergentes; el
    WebView empieza y termina sin cookies, almacenamiento, caché ni historial, y `onRenderProcessGone` no tumba la app.
    La cookie solo pasa por memoria y nunca se registra. Si no hay WebView (algunos Fire TV y Android TV lo traen
    desactivado y `WebView(context)` lanza), la página no abre en 25 s o el servicio rechaza la sesión, se dice con
    claridad (Reintentar · Volver). **Riesgo**: la TX8 trae WebView Chromium 74; Google o Spotify podrían rechazar un
    navegador tan antiguo. Se muestra lo que muestre la página y, por debajo de Chromium 90, el encabezado sugiere
    actualizar «Android System WebView». Tampoco se comprobó el tamaño del texto de la página a 720p / 160 dpi.
144. **Ajustes › Cuentas** — *Claude*. Primera sección de Ajustes y entrada del foco (antes era «Automático»): estado de
    YouTube Music y Spotify («Conectada como …», filas de solo lectura) y solo las acciones que hacen algo
    (`TvAccountKeys.rows`): Iniciar sesión, Cambiar de cuenta (solo con 2+ cuentas; diálogo con la cuenta en uso
    enfocada), Añadir otra cuenta, Cerrar sesión (confirmación con «Cancelar» primero) y Sincronizar ahora con lo que
    está pasando («Importando playlist… (3 de 12)», «En cola…» sin red, el error) o «Última sincronización: hace 5 min».
    Los avisos («Sesión iniciada como …») salen por los avisos de la raíz (`TvRoot` pasa `notices::show`, única línea
    tocada ahí).
145. **Sincronización en la TV** (`TvAccountSession`, arrancada desde `TvApp`) — *Claude*. Igual que el teléfono: al
    iniciar sesión o cambiar de cuenta se sincroniza (`SyncRepository.syncNow`) y se programa la periódica de 12 h; al
    cerrar la última sesión se cancela. A diferencia del teléfono, solo se programa al ver alguna cuenta: el primer
    valor de `AccountRepository.accounts` es «sin cuentas» (el Keystore se lee un instante después) y `schedulePeriodic`
    cancela en ese caso, así que cancelar y reprogramar reiniciaría el plazo de 12 h en cada arranque. **Hallazgo sin
    arreglar**: `app/.../MainActivity.kt` hace justo eso; si la cuenta tarda en leerse, la sincronización periódica del
    teléfono podría no llegar nunca a ejecutarse si se abre la app al menos cada 12 h. La fecha de la última
    sincronización sin errores se guarda en preferencias normales (`tv_accounts`, no es un secreto), también cuando la
    lanza WorkManager con la app cerrada.
146. **Inicio personalizado y caché por cuenta** — *Claude*. `TvHomeViewModel.build` (puro) combina, sin filas vacías y
    como mucho 8 (`MAX_ROWS`, por las cajas de 2 GB): Continuar escuchando · Para ti (`PersonalRepository.forYou`) ·
    Tus playlists (espejos de YouTube Music y Spotify, solo con cuenta) · Hecho para ti (mixes) · hasta 5 filas del
    Inicio de YouTube Music, que llega personalizado con la cookie. El destacado sigue siendo lo último escuchado (o lo
    primero de Para ti). Al cambiar de cuenta se recarga a la fuerza y, mientras llega lo nuevo, se sigue viendo lo
    anterior (sin saltos ni esqueleto); al terminar una sincronización se recalcula lo personal. `CatalogRepositoryImpl`
    guarda Inicio y Novedades en `page_cache` por cuenta (`accountCacheKey`: `home` sin cuenta, `home@<hash del id>`
    con ella; el @usuario no queda en claro en la base sin cifrar) y espera a que se lean las cuentas antes de elegir la
    clave (antes, la primera petición podía salir sin cookie y guardarse como anónima). En el teléfono, la siguiente
    carga del Inicio tras iniciar sesión ya es la de la cuenta (antes podía servirse la anónima hasta 30 min). `TvPlayActions` reproduce las playlists locales
    (espejos) desde Room y las virtuales (`mix_*`) desde `PersonalRepository`: con su id, YouTube no las encuentra.

## Decisiones TV (fase 2: Buscar, Biblioteca y detalles, 2026-12-28)

Nada de esta sección se probó todavía en un televisor: solo en tests JVM y Robolectric (960 × 540 dp).

147. **Buscar** (`tv/.../search/`) — *Claude*. Teclado propio de 10 columnas en orden alfabético con Ñ, `&'-`, números y
    Espacio · Borrar · Limpiar · Buscar; nunca abre el teclado del sistema. Las flechas se resuelven por índice
    (`TvKeyboard.move`, puro): mantener una flecha recorre la rejilla al ritmo de `KeyRepeatThrottle` y al salir por un
    borde se deja a la búsqueda de foco normal (barra, sugerencias, resultados); `focusRestorer` devuelve la última
    tecla. OK actúa al bajar la tecla (más rápido que al soltarla) y Borrar se repite mientras se mantiene. El teclado
    no lee la consulta: escribir solo recompone el campo de texto. Un teclado físico o los números del mando también
    escriben. Voz: el botón aparece solo si `queryIntentActivities(ACTION_RECOGNIZE_SPEECH)` encuentra un reconocedor
    (`<queries>` en el manifiesto; Robolectric no tiene, así que los tests no lo ven). Sugerencias en vivo con
    `debounce` de 250 ms, sin repetir la consulta normalizada, `mapLatest` y LRU de 50 (`liveSuggestions`, probado con
    tiempo virtual); con la consulta vacía, las búsquedas recientes y «Abiertos hace poco». Al buscar se piden en
    paralelo **solo las primeras páginas** de Canciones, Videos (tarjetas 16:9), Álbumes, Artistas y Playlists: 5
    peticiones por búsqueda, ninguna por tecla. `:tv` no tiene `paging-compose`: `firstPage` usa un
    `PagingDataPresenter` mínimo (API pública de `paging-common`, que ya llega por `:core:domain`) y se cancela tras
    la primera carga; un fallo de la fuente se propaga. Cada fila muestra su esqueleto hasta llegar; si todas fallan,
    «No se pudo buscar» con Reintentar; si ninguna trae nada, «Sin resultados». La búsqueda se guarda en el historial y
    lo abierto en `recentSearchItems`. Atrás desde resultados o sugerencias vuelve a la última tecla; desde el teclado,
    regla general. Editar la consulta oculta los resultados anteriores (como en el teléfono).
148. **Texto desde el teléfono** — *Claude*. `search/TvTextInbox.kt` tiene el contenido exacto acordado con el agente
    de la conexión (el suyo será idéntico). `TvSearchEntryViewModel` (lo crea `TvRoot`) lo escucha mientras la app está
    abierta: deja el texto en `TvSearchRequests` (un `StateFlow` que Buscar recoge una vez, así no se pierde si Buscar
    aún no existía) y `TvShell(openSearch)` abre Buscar con el foco dentro. El texto se limpia (una línea, espacios
    colapsados, 80 caracteres) y se busca al momento. La voz usa el mismo camino (`TvSearchViewModel.external`).
149. **Biblioteca y detalles** (`tv/.../library/`, `tv/.../browse/`) — *Claude*. Filas en el orden del encargo:
    Favoritas, Tus playlists, Álbumes guardados, Artistas guardados, Escuchado recientemente y Descargas (solo
    terminadas); las vacías no salen (`TvLibraryState.build`, puro). Las playlists dicen su origen (Ondara, YouTube
    Music, Spotify); si ninguna viene de una cuenta, la fila lo indica («Las de tu cuenta, en Ajustes › Cuentas»).
    Vacía: explica qué aparecerá y que las playlists de la cuenta se ven iniciando sesión en Ajustes › Cuentas, con
    «Buscar música» y «Abrir Ajustes» (navegan de verdad por `LocalTvNavigate`, que da `TvShell`). OK en Favoritas o
    Descargas suena la lista desde esa canción; en lo escuchado, la canción sola; en álbumes, playlists y artistas abre
    su detalle. **Todas las playlists de la biblioteca son locales** (`isLocal`, también los espejos de las cuentas):
    el detalle las lee de Room (`playlist` + `playlistSongs`), no del catálogo; las de búsqueda, del catálogo (solo la
    primera página de canciones: falta pedir las continuaciones). Detalle: cabecera con la portada desenfocada a todo
    el ancho (`SoftBlurArtwork` + `vividDim(0.78)` en capa fuera de pantalla con máscara, igual que el cartel de
    Inicio), portada nítida de 200 dp (redonda en artistas), Reproducir y Aleatorio, lista de canciones (álbum con
    número de pista, playlist con miniatura; OK suena desde esa) y, en artistas, «Canciones populares» (10) y hasta 6
    filas del catálogo (álbumes, sencillos, vídeos en 16:9…). Mientras carga, Reproducir ya se puede pulsar: empieza al
    llegar las canciones (así siempre hay foco y no hay botón muerto); sin canciones no hay botones y sale «Volver».
    `TvPlayActions.playList` (nuevo, aditivo) reproduce una lista cargada y abre «Reproduciendo» con la misma regla de
    `started`. Un único `TvDetailViewModel` con LRU de 8 estados (`stateIn` con 5 s): volver a un detalle no recarga.
150. **Pila de detalles y foco** (`TvBrowseHost`, `TvBrowseStack`) — *Claude*. Buscar y Biblioteca llevan su propia
    pila (artista → álbum → …, tope 6, se guarda con `rememberSaveable` y sobrevive a cambiar de destino). Solo se
    compone el nivel visible; cada nivel guarda lista y `TvFocusMemory` en un `SaveableStateHolder`, y al cerrarse se
    libera su estado (`removeState`). Al abrir o cerrar, el foco entra en el nivel nuevo con `requestFocus` y su
    `focusProperties.onEnter` lo lleva al último elemento (la tarjeta desde la que se abrió) o a Reproducir. Atrás
    cierra el detalle solo con el foco en el contenido; desde la barra lateral sigue la regla barra → Inicio → salir.
    `TvRoot.kt` solo cambia las rutas de Buscar y Biblioteca, `openSearch` y `LocalTvNavigate`. Rendimiento: listas
    perezosas con claves estables y `contentType`, portadas al tamaño exacto en píxeles (44 dp en filas de canciones),
    el teclado no recompone al escribir y la cabecera del detalle se pinta una vez en una capa. Tests: lógica pura
    (`TvSearchLogicTest`, `TvBrowseLogicTest`), recorridos de foco (teclado → resultados → Atrás; Biblioteca → detalle
    → Atrás a la misma tarjeta; artista → álbum → Atrás dos veces; Biblioteca vacía → Buscar; texto del teléfono abre
    Buscar) y capturas en los tres niveles (Buscar vacío, escribiendo, cargando, resultados, sin resultados, Biblioteca
    llena y vacía, detalle de álbum y de artista). Pendiente: probar en la TX8 (fluidez del teclado con la flecha
    pulsada y de las filas de resultados), continuaciones de playlists largas del catálogo y un teclado con acentos.

## Decisiones TV (fase 4: Ondara Connect, 2026-12-28)

El teléfono controla el televisor como Spotify Connect. Especificación completa (para una futura app de webOS) en
`docs/connect/PROTOCOLO.md`. Probado con pruebas JVM (incluida una de extremo a extremo por la interfaz de bucle) y
Robolectric/Roborazzi; **no se probó aún entre un teléfono y un televisor reales**.

154. **Módulos** — *Claude*. `:core:connect` es JVM pura (curva, SPAKE2, AES-GCM, WebSocket, mensajes, servidor y
    cliente) para probarla sin Android y portarla. `:connect` (Android) une ambos lados: NSD, identidad del aparato,
    emparejamientos en `SecretStore` (`connect.phones.v1` en la TV, `connect.tvs.v1` en el teléfono), `PhoneConnect` y
    las conversiones `Song` ↔ `Track`. `:feature:connect` es la interfaz del teléfono y, por excepción, depende de
    `:connect` (no hay otro sitio para un estado compartido de proceso). En la TV, `tv/.../connect/` (servidor,
    código en pantalla) y `tv/.../settings/TvConnectSettings.kt`; `:tv` sigue sin depender de `:app` ni `:feature:*`.
155. **Emparejamiento con SPAKE2 y no ECDH + código** — *Claude*. Un Diffie-Hellman confirmado con el código de 6
    dígitos deja a quien esté en medio probar el millón de códigos sin conexión; SPAKE2 (RFC 9382, P-256) solo permite
    probar uno por intento en línea. La aritmética de curva es propia (≈ 150 líneas de `BigInteger`, escalera de
    Montgomery de 256 pasos fijos) porque la JDK y Android no exponen suma de puntos y no vale la pena una dependencia
    (Bouncy Castle) para esto; comprobada contra el ECDH de la JDK y contra una implementación independiente en Python
    (vectores en el documento). Límite: cada 5 fallos (código malo, caducado, cancelado o conexión cortada) bloquea
    30 s, doblando hasta 1 h; global y no por IP (en una LAN la IP la elige el atacante). Un emparejamiento a la vez;
    el código caduca a los 2 min. Hasta 16 aparatos recordados por lado.
156. **Autenticación y cifrado** — *Claude*. Cada conexión: reto-respuesta HMAC con nonces de ambos lados (la TV prueba
    también que conoce el secreto) y claves de sesión HKDF por sentido; después todo va en AES-256-GCM con número de
    secuencia estricto (sin repeticiones ni reordenación). Se cifra, y no solo se firma, porque lo que se busca y lo que
    suena es privado; GCM cuesta lo mismo y está en la JDK, Android 8+ y Web Crypto. No viajan credenciales: solo ids
    públicos de YouTube Music y portadas de una lista de hosts (`ytimg.com`, `googleusercontent.com`, `ggpht.com`,
    `scdn.co`); las canciones locales o de servidores propios no mandan id ni portada (sus URL pueden llevar tokens) y
    no se pueden pasar a la TV. Nada de códigos, secretos ni claves en `Log`.
157. **WebSocket a mano, sin OkHttp** — *Claude*. Servidor y cliente RFC 6455 propios (≈ 400 líneas): el servidor hace
    falta igual (OkHttp no lo tiene) y así ambos extremos validan lo mismo: máscara según el lado, RSV a 0, longitudes
    mínimas, tamaño comprobado antes de leer el cuerpo (4 KiB sin autenticar, 256 KiB después: el peor `transfer` de
    100 pistas mide ~190 KB), control ≤ 125 B, UTF-8 estricto, ritmo 40/20 por s, latido de 15 s, cola de escritura
    acotada (si el otro lado no lee se corta en vez de bloquear). El servidor solo acepta direcciones de red local,
    8 conexiones y 4 teléfonos; el apretón tiene 10 s y autenticarse 30 s. Un `error` se manda antes de cerrar
    (`closeAfterSending`).
158. **Descubrimiento** — *Claude*. NSD (`_ondara._tcp`, TXT `v` e `id`, puerto 47810 o uno libre). `NsdManager` usa el
    demonio mDNS del sistema: no hace falta `MulticastLock` ni `CHANGE_WIFI_MULTICAST_STATE`; solo `INTERNET`. Con
    targetSdk 36 no se pide `ACCESS_LOCAL_NETWORK`; los dos manifiestos llevan el aviso y el documento explica qué hacer
    al pasar a 37. Las resoluciones van de una en una (Android < 14 falla con varias a la vez).
159. **Servidor en la TV** (`TvConnect`) — *Claude*. Activo mientras la app está a la vista o suena música; 60 s después
    de que no se dé ninguna de las dos se para (servidor, anuncio y publicación), para no gastar memoria ni red en cajas
    de 2 GB. Las órdenes van al `PlayerController` existente en el hilo principal (`play`/`pause` no alternan, así que
    repetirlas no hace daño); `transfer` sustituye la cola, busca la posición y abre «Reproduciendo»; volumen por
    `AudioManager` (con su indicador del sistema); `play_media` usa `TvPlayActions`. Estado completo al autenticar, en
    cada cambio (como mucho 4 por s) y posición cada segundo mientras suena.
160. **Código en la TV y ajustes** — *Claude*. El código sale en un diálogo encima de cualquier pantalla con el nombre
    del teléfono, los 6 dígitos en dos grupos y la cuenta atrás; el foco va a «Cancelar» y Atrás cancela (cuenta como
    fallo). Lectores de pantalla leen los dígitos separados. Ajustes › «Teléfonos conectados» (archivo propio,
    una línea en `TvSettingsScreen.kt`) muestra el nombre con el que se anuncia la TV y cada teléfono con «Olvidar»
    (corta su sesión al momento).
161. **Texto a Buscar** — *Claude*. `search_text` entra por `TvTextInbox` (contenido acordado con la fase de Buscar):
    al fusionar con Buscar se quedó su mecanismo (decisión 148): `TvConnect` solo publica el texto y
    `TvSearchEntryViewModel` abre Buscar, que no lo pierde aunque aún no estuviera abierta. Se quitó la entrega
    diferida por fotogramas que traía esta fase, que hacía lo mismo por otro camino.
162. **Teléfono** — *Claude*. Botón de dispositivos (icono de emisión) en la barra mini y en el reproductor; si no hay
    `LocalOpenDevices` (otras pantallas, pruebas) todo queda como antes. Lista de televisores (encontrados y ya
    emparejados, con esqueletos mientras busca y un texto si no aparece ninguno a los 6 s), hoja del código que se
    envía sola al sexto dígito, y un mando a pantalla completa (portada, progreso con búsqueda, controles, volumen,
    escribir en Buscar de la TV, «A continuación» con salto, desconectar). «Reproducir en el televisor» pasa la cola
    (hasta 100 pistas públicas alrededor de la actual) con su posición y pausa el teléfono solo cuando la TV confirma.
    Conectado, la barra mini muestra la TV y el reproductor del teléfono no se abre; si la red cae se reintenta una
    vez; si la TV olvidó el teléfono, el teléfono lo olvida también y ofrece emparejar de nuevo. Pendiente: escribir
    la IP a mano (redes que bloquean mDNS), `play_media` desde la interfaz del teléfono (la TV ya lo acepta), prueba
    de Atrás con tecla real en el diálogo del código y prueba con aparatos reales.

## Decisiones TV (fase 5: el teléfono como Spotify Connect, 2026-12-28)

Queja del usuario tras probar la fase 4 en un teléfono y una caja reales: al conectar sonaba la cola propia de la TV y
lo que se buscaba o tocaba en el teléfono sonaba en el teléfono. Ahora elegir el televisor transfiere y, mientras
dura la sesión, todo lo que se toque en el teléfono suena en la TV. Probado con JUnit (planificador, gancho, estado
combinado, protocolo y extremo a extremo por la interfaz de bucle) y compilado; **no se probó aún en aparatos reales**.

163. **Un gancho de redirección en el reproductor, no pantalla por pantalla** — *Claude*. `core:domain` define
    `PlaybackAction` (lo que pide una pantalla, la notificación o los auriculares), `PlaybackRedirect` (`fun redirect
    (action): Boolean`; `true` = ya atendida, no se toca el reproductor local) con `PlaybackRedirect.None`, y
    `PlaybackRedirectSlot`, el objeto del proceso donde se instala. `PlayerControllerImpl` lo consulta en `play`,
    `playShuffledFrom`, `playNext`, `addToQueue`, `togglePlayPause`, `setPlaying` (notificación, pantalla de bloqueo,
    auriculares, coche, widget), `next`, `previous`, los dos `seekTo`, `seekBy`, `skipToIndex` (la cola del teléfono
    desde esa canción) y `startRadio`; además, si el reproductor local se pone a sonar por otro camino (reanudar desde
    el sistema con la app cerrada) con la redirección activa, se pausa y la orden va a la TV. Ondara Flow extiende la
    cola local por `appendToQueue`, que no se redirige (la TV extiende la suya). `PlayerController.pauseHere()` (con
    implementación por defecto, así los dobles de prueba no cambian) pausa aquí sin pasar por el gancho. Se revisaron
    todos los puntos de entrada (Buscar, Inicio, Biblioteca y Dispositivo, Álbum, Playlist, Artista, Radio, Noticias,
    Perfil, Sin emparejar de Spotify, `SongMenu`, `MainActivity.queueNext`, `StartOndaraFlowUseCase`, la cola del
    reproductor, widget y `PlaybackService`/`DacVolumePlayer`): todos pasan por `PlayerController`. Una ranura y no un
    enlace de Hilt: la TV y las pruebas siguen con `None` sin configurar nada y no hay ciclo (el mando también usa el
    `PlayerController`). Sin televisor, cada punto añade una llamada que devuelve `false`: el teléfono funciona igual.
164. **Elegir el televisor = transferir** — *Claude*. `PhoneConnect` instala `ConnectRedirector` al crearse; está
    activo con `Connected` y con `Connecting(reconnecting = true)` (corte de red con la sesión abierta: la música sigue
    siendo de la TV y se avisa «Reconectando con …»). Al autenticarse tras elegir o emparejar la TV
    (`TransferOnConnect`, armado solo en `connect()`), `ConnectStart` decide: si el teléfono tiene cola se manda
    `transfer` como antes (hasta 100 pistas públicas alrededor de la actual, posición) **con su estado**: si sonaba,
    suena; si estaba en pausa, queda en pausa en la misma posición (lo mismo que en el teléfono, como Spotify). El
    teléfono se pausa al llegar el `ack`, también si la TV la rechaza (se avisa; la música ya es de la TV). Sin cola se
    adopta lo de la TV; si todo era local o de servidores propios, se avisa y se adopta. La reconexión automática se
    autentica sin volver a transferir (la TV ya tiene la cola, quizá cambiada desde su mando).
165. **Qué se manda por cada orden** (`ConnectRedirectPlanner`, puro) — *Claude*. Tocar una canción de una lista manda
    `transfer` con **la lista** y la tocada en `index`, no `play_media`: así la TV conserva el contexto («Siguiente»
    sigue por los resultados, el álbum o la playlist), y para una canción suelta (`playSelectedSong` = lista de una)
    la TV arma con su propio `PlayerControllerImpl` la misma cola extensible que el teléfono; `play_media` solo lleva
    un id y daría lo mismo en el mejor caso. Aleatorio sortea la lista (la primera también); desde una fila, la tocada
    va primero. Radio: `transfer` de una pista con `radio` (la TV llama a su `startRadio`). «Añadir a la cola» y
    «Reproducir a continuación»: `queue_add`/`queue_next`. Play/pausa alterna según el último estado de la TV;
    buscar relativo usa la posición extrapolada. **Lo que no puede salir no sale**: si la canción tocada es `local:` o
    `srv.` se avisa «Esta canción solo puede sonar en el teléfono» y no suena en ninguna parte (reproducirla a
    escondidas en el teléfono mientras la TV suena serían dos músicas a la vez); en una lista, las no públicas se
    saltan, y al añadir a la cola se avisa si alguna quedó fuera. Sin conexión momentánea se avisa y tampoco suena aquí.
166. **Protocolo v2: `queue_add`, `queue_next` y `transfer.radio`** — *Claude*. Tipos nuevos exigen versión (un `t`
    desconocido se rechaza con un `error` sin `ref`): `Protocol.VERSION = 2`, `MIN_VERSION = 1`, así teléfonos y TV
    de la fase 4 siguen hablando con los nuevos. `ConnectClient.tvVersion` sale del saludo; con una TV v1 las órdenes
    de cola no se mandan: si en la TV no suena nada se usa `transfer`, si no, se pide actualizarla. Validación: 1–100
    pistas, todas con id público y textos/portadas válidos (la misma regla que `transfer`); `radio` solo con una pista.
    En `TvConnect`, `queue_add` → `addToQueue`; `queue_next` → `playNext` de cada pista al revés (quedan en su orden),
    o `play` si la TV no tenía cola; `radio` → `startRadio` y abre «Reproduciendo». `PROTOCOLO.md` documenta las
    órdenes, la tabla de versiones y el comportamiento esperado de un cliente (para la app de webOS).
167. **Interfaz: estado combinado aparte, no dentro de `PlayerController.state`** — *Claude*. `TvNowPlaying` (puro,
    `PhoneConnect.nowPlaying`) es `null` cuando suena el teléfono y, si no, lleva el televisor, lo último que contó y
    «Sonando en …»/«Reconectando con …»; al reconectar descarta el estado viejo en vez de inventarlo. Se descartó
    mezclar el estado remoto en `PlayerController.state`: lo leen todas las pantallas (filas resaltadas, letras
    sincronizadas con la posición local, canvas, ecualizador, cola editable, temporizador, información del flujo) y
    cualquier fallo afectaría al teléfono sin TV. La mini barra de la TV muestra portada, título, «Sonando en …» con
    el icono de dispositivo resaltado, play/pausa y el progreso en vivo (una línea que solo se redibuja). El
    reproductor completo durante la sesión es `ConnectRemoteScreen` (encabezado «Sonando en», progreso con búsqueda,
    anterior/play/siguiente, volumen, «A continuación» con salto). Al conectarse ya no se abre solo: la hoja se cierra
    y se sigue donde se estaba para seguir buscando y tocando; si se eligió la TV desde el reproductor completo, se
    pasa a ver el de la TV. «Pasar lo que suena en este teléfono» deja de ser un paso: solo queda en «Nada sonando»
    como reintento. «Buscar en el televisor» queda como extra, debajo de la cola.
168. **Soltar el televisor** — *Claude*. Desconectar (o volver a «Este teléfono») cierra la sesión: la TV sigue
    sonando, como Spotify al soltar un altavoz, y el teléfono queda con su cola local en pausa; desde ahí todo vuelve
    a sonar en el teléfono. Cerrar la app no corta la TV (el servidor no pausa al cerrarse una sesión). Pendiente y
    no hecho a propósito: copiar la cola de la TV al teléfono al soltarla; reordenar o quitar de la cola, aleatorio,
    repetir y temporizador siguen siendo locales mientras hay sesión (no hacen sonar nada); la notificación del
    sistema sigue mostrando la canción local en pausa (sus botones sí van a la TV); prueba con aparatos reales.

## Decisiones TV (fase 6: la TV dentro del reproductor de siempre, 2026-12-28)

Petición del usuario: «Entonces haz que cada que reproduzca una canción en el celular salga en el tele y no como un
modo aparte». El reproductor del teléfono (completo en todos sus diseños, mini en todos los temas, cola y letra) pasa
a mostrar lo que suena en la TV durante la sesión; desaparecen `ConnectRemoteScreen` y la mini barra sustituta. Probado
con JUnit (estado mostrado, conversión, «Este teléfono», volumen, filas del selector y reglas de reconexión) y
compilado; **no se probó en aparatos reales** (ni teclas de volumen, ni notificación, ni NSD al abrir la app).

169. **`RemotePlayback` en `core:domain`, con «nada remoto» por defecto** — *Claude*. `RemoteSession` (nombre de la
    TV, reconectando, estado de reproductor o `null` si aún no llegó, volumen si se puede cambiar) y la interfaz
    `RemotePlayback` (sesión, posición, saltar a una fila, volumen); `RemotePlayback.None` nunca tiene sesión.
    `displayedPlayer(local, remote)` elige qué se ve: sin sesión devuelve **el mismo objeto** local (el teléfono sin TV
    es idéntico); con sesión, el de la TV (vacío mientras no llega, para no enseñar la canción del teléfono en pausa)
    conservando el temporizador local. `PlayerController.state` no cambia. La implementación (`ConnectRemotePlayback`)
    vive en `:connect` y se enlaza con `@Binds` en `:feature:connect` (solo el teléfono); `:feature:*` solo ve
    `:core:*`. `:playback` la recibe con `@BindsOptionalOf` (la TV no la tiene).
170. **Conversión del estado de la TV** (`RemoteDisplay`, puro) — *Claude*. Cola mostrada = actual + `upcoming` (la TV
    no manda lo que ya sonó), actual en la fila 0; `skipToShown` la traduce al índice absoluto de la TV. `Track.toSong`
    sin álbum (no hay id de álbum que abrir). Las pistas sin id público llevan `local:ondara-connect/<fila>`: la
    interfaz ya oculta Me gusta, compartir, radio y vídeo para lo no público, así nada se inventa. Al reconectar se
    sigue viendo lo último, quieto y «cargando». Lo que la TV no cuenta (aleatorio, repetir, calidad, contexto) queda
    en su valor neutro.
171. **Indicador tipo Spotify dentro de la interfaz normal** — *Claude*. `LocalPlaybackDevice` (core:ui) lo provee
    `PlayerHost`. En el completo, una franja «Sonando en …»/«Reconectando con …» en acento abajo (abre el selector);
    en las tres minis el subtítulo pasa a ser ese texto con el icono de emisión; el botón de dispositivos se resalta en
    acento y anuncia «Sonando en …. Cambiar de dispositivo». La cola enseña «N canciones · Sonando en …».
172. **Notificación, pantalla de bloqueo y sesión del sistema** — *Claude*. `DacVolumePlayer` (el `Player` de la
    `MediaSession`) devuelve `RemoteSessionState` durante la sesión: una sola fila con título, «artista · Sonando en …»,
    portada y duración de la TV; posición extrapolada; play/pausa, anterior/siguiente y buscar siguen yendo al
    controlador (que los redirige a la TV). `PlayerControllerImpl` crea la sesión al empezar una sesión de TV aunque el
    teléfono no haya sonado. Al terminar vuelve sola la del teléfono. Sin TV, `getState()` es el de siempre.
173. **«Este teléfono» recupera la música** — *Claude*. `PhoneConnect.takeBack()`: plan puro `TakeBack` (actual +
    siguientes de la TV, solo ids públicos, en la posición extrapolada y sonando o en pausa como allí), `pause` a la TV
    y cierre de la sesión **antes** de tocar el reproductor (si no, la cola volvería a la TV). Si la actual no es
    pública se empieza la siguiente desde 0; si nada es público, se avisa. La fila dice «Escuchar en este teléfono»;
    «Desconectar» (la TV sigue sonando) pasa al menú de tres puntos de la TV.
174. **Teclas de volumen → volumen de la TV** — *Claude*. Con la app delante, `MainActivity.dispatchKeyEvent` las
    consume y llama `RemotePlayback.setVolume`, con un aviso breve «Volumen de …» (barra). En segundo plano y con la
    pantalla bloqueada, la sesión de Media3 pasa a remota (`DeviceInfo.PLAYBACK_TYPE_REMOTE` + órdenes de volumen del
    aparato; Media3 crea el `VolumeProviderCompat`) y el sistema lleva las teclas a `handleSetDeviceVolume`/`Increase`/
    `Decrease`. TV con volumen fijo: no se intercepta nada y la sesión no es remota (el teléfono sigue con su volumen).
    El nivel se ajusta a 0…máximo (`RemoteDisplay.volumeTarget`) y se refleja al momento. «Silenciar» baja a 0 (el
    protocolo no tiene silencio propio).
175. **Lo que es solo del teléfono durante la sesión** — *Claude*. Aleatorio y repetir se ven atenuados y explican que
    se eligen en la TV (el protocolo no los tiene y añadirlos exigía tocar el reproductor de la TV, fuera de esta
    fase). Ecualizador/efectos (velocidad incluida), información de audio/DAC y el modo video del teléfono se ocultan,
    con una línea que lo explica en el menú. La cola es de solo lectura (tocar salta en la TV; sin quitar ni mover). El
    temporizador sigue y al acabar pausa la TV (el trabajo del temporizador pasa por el gancho de redirección).
176. **Selector de dispositivos como Spotify** — *Claude*. Arriba «Dispositivo actual» (nombre en acento, barras
    animadas si suena, volumen de la TV si no es fijo); debajo «Elegir dispositivo» con «Este teléfono» primero y los
    demás televisores («Emparejado», «Nuevo · pide código»). Menú de tres puntos por fila: «Buscar en el televisor»
    (solo la conectada; abre una hoja con el campo, ya no está en la vista principal), «Desconectar» y «Olvidar». Dos
    televisores con el mismo nombre se distinguen por el final de su IP («IP …23»). Con la TV conectada pero sin nada
    sonando queda una barra mínima «Nada sonando en …» en lugar del mini-reproductor.
177. **Botones optimistas** — *Claude*. Play/pausa y buscar se reflejan al enviarse (la posición se fija en la de ese
    momento para que no salte); el siguiente `state` de la TV manda.
178. **Recuperar el control al abrir la app** — *Claude*. `LastActiveTv` guarda el id público y el nombre de la última
    TV con sesión (nada secreto; se borra al elegir «Este teléfono», desconectar a propósito u olvidarla).
    `ConnectAutoResume`, solo con la app a la vista: busca esa TV con NSD unos segundos y `PhoneConnect.resume` se
    conecta **sin transferir y sin emparejar**, invisible hasta el primer `state`: si allí suena algo y el teléfono
    calla, se adopta; si no, se suelta sin que la interfaz cambie. Tras un corte (falla el reintento de 2 s) reintenta
    con esperas crecientes 15 s → 30 s → 1 min → 2 min mientras la app siga delante; en segundo plano no busca ni abre
    sockets. La búsqueda NSD se comparte con el selector (contador). Pendiente: aviso en la TV «{Teléfono} se conectó»
    y «Controlado desde …» (recomendable 7, no hecho para no tocar la pantalla de la TV en esta fase); pruebas en
    aparatos reales.
