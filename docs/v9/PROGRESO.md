# Ondara v9 · Registro de progreso

Base: `feat/v8-mochy` @ `42a10dc` (0.3.18). Publicado como Ondara 0.3.19 (3019).
Gradle serializado: `flock /tmp/ondara-gradle.lock ./gradlew … --offline --max-workers=1` (9 GB de RAM).

## Tareas

| # | Tarea | Prioridad | Responsable | Estado | Archivos |
|---|---|---|---|---|---|
| 1 | Recientes / Más escuchado → cola de 1 canción + Flow | Crítica | Codex GPT-6.3 Astra | Implementado; Codex se quedó sin cupo antes de su verificación final, Claude compiló e integró | Home.kt, Search.kt, Library.kt, PlayerController.kt |
| 2 | Aleatorio empieza siempre por la 1.ª | Crítica | Codex GPT-6.3 Astra | Implementado con simulación de 100 000 arranques (QueueStartTest) | QueueShuffler, MediaQueue, PlayerControllerImpl |
| 3 | Auditoría de colas (A→B→C, duplicados, restauración) | Crítica | Codex GPT-6.3 Astra | Implementado (PendingPlayback, ocurrencias con identidad) | PlayerController, MediaQueue |
| 4 | Política de red, búfer, precarga, recuperación | Alta | Codex GPT-6.3 Astra (2.º hilo) | Implementado; sin mediciones físicas | PlaybackNetwork, PlayerFactory, StreamResolver, StreamProbe, DownloadTransfer |
| 5 | Quitar bloque «¡Gacha por aquí!» de Cupertino | Alta | Claude | Implementado y compilado | ThemeSpec.homeRandomHero, cupertino.json, Home.kt |
| 6 | Referencias Apple Music (Agente A) | Visual | Claude (delegado) | Hecho | REFERENCIAS_APPLE_MUSIC.md |
| 7 | Referencias Spotify (Agente B) | Visual | Claude (delegado) | Hecho | REFERENCIAS_SPOTIFY.md |
| 8 | Perfil de gustos, ranking, MMR, señales | Alta | Claude | Implementado + TasteEngineTest | core/domain/taste, TasteRepositoryImpl, PersonalRepositoryImpl |
| 9 | Ondara Flow personalizado y saltos voluntarios | Alta | Claude | Implementado | UseCases.kt, PlayerControllerImpl.next |
| 10 | Cupertino iOS 26 (píldora flotante, mini cápsula, material, estantes, reproductor, letras, spring) | Visual | Claude | Implementado; capturas pendientes | cupertino.json, MiniPlayer, MusicRows, Home, FullPlayer, Tokens |
| 11 | Spotify 2026 (mini tintado, play blanco, cabecera de Inicio, píldoras, accesos 48 dp, detalle centrado, verde #1ED760) | Visual | Claude | Implementado; capturas pendientes | spotify.json, MiniPlayer, HomeSpotify, SpotifyChrome, SpotifyDetail, PlayerControls |
| 12 | Ajustes reorganizados + buscador + Personalización | Visual | Claude | Implementado | SettingsScreen, SettingsViewModel |
| 13 | Menú de canción: más similar / no me interesa / menos artista | Alta | Claude | Implementado | SongMenu.kt |

## Decisiones

- Cupertino: el bloque de reproducciones aleatorias se controla con la capacidad de tema `homeRandomHero` (por defecto `true`;
  `false` en `cupertino.json`). Otros temas y la función de aleatorio no cambian. «Top Picks para ti» → «Selecciones para ti».

- Tema Spotify: la regla de «aspecto congelado» de `docs/TEMA-SPOTIFY.md` se levanta para v9 por petición expresa del
  propietario. `SpotifyThemeFrozenTest` se actualizó (verde `#1ED760`).
- Codex agotó su cupo en ambos hilos; Claude continuó con sus propios recursos (integración, compilación, pruebas).

## Pendientes

## Colas y aleatorio (Codex)

- **Selección individual.** `HomeViewModel.open` filtraba todas las canciones de la sección y enviaba la lista entera.
  Los tres diseños de Inicio y la vista ampliada de Mochy comparten `HomeEvent.Open`. Recientes, Más escuchadas
  e Historial ahora usan `PlayerController.playSelectedSong`, igual que la fila de Historial de Biblioteca.
  En Buscar, `PlayLive` ya lo usaba pero `Open` forzaba la radio incluso con Flow apagado. Ambos respetan ahora
  el ajuste y mantienen la elección de la versión de audio. No hay una playlist virtual de Recientes ni de Más escuchadas.
  Replay, las listas reales y virtuales, los álbumes y las acciones explícitas de cola mantienen su contexto.
- **Inicio aleatorio.** Los botones de álbum y playlist enviaban el índice 0. El controlador lo fijaba como la pista
  actual al ejecutar Fisher–Yates, así que la primera posición quedaba fuera del sorteo antes de llegar a Media3.
  `QueueShuffler` sortea entre las apariciones disponibles y excluye el último id de inicio cuando hay alternativa.
  `MediaQueue` instala una sola permutación antes de preparar y reproducir, con el aleatorio nativo de ExoPlayer apagado.
  Una fila elegida con aleatorio activo se mantiene al principio. Al alternar durante la reproducción se conserva
  la ventana actual. La restauración por id y `distinct()` perdía duplicados. Ahora cada aparición tiene identidad
  propia y se respetan las eliminaciones y las incorporaciones manuales o de Flow.
- **Paginación y concurrencia.** `PlaylistViewModel` comparte con Descargas la lectura de las continuaciones fuera del
  hilo principal y detecta tokens repetidos. Sin conexión se consideran los documentos locales y las descargas completas.
  `PendingPlayback` cancela cargas anteriores de páginas, dado, archivo, radio de artista, inicio de Flow o preparación
  del aleatorio. Una respuesta tardía no sustituye una selección posterior. La extensión de Flow vuelve a comprobar
  semilla, ajuste, repetición y posición antes de añadir recomendaciones.
- **Archivos principales.** En `core/domain`, `PlayerController.kt`, `QueueShuffler.kt`, `PlaybackQueue.kt` y
  `StartOndaraFlowUseCase.kt`. En `playback`, `PlayerControllerImpl.kt` y `MediaQueue.kt`. En los módulos de pantalla,
  `Home.kt`, `Search.kt`, `Library.kt`, `Artist.kt` y `Playlist.kt`. Álbum solo requiere pruebas.
- **Pruebas de dominio.** Pasaron la simulación con semilla fija de 100.000 arranques independientes y otros 100.000
  consecutivos (diez posiciones, de 9.500 a 10.500 inicios por posición), los casos de 0, 1, 2 y 10.000 pistas y la
  carrera A → B → C con dos lecturas que tardan en atender la cancelación.
