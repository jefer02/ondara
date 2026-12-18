# Ondara v9 · Pruebas

Todas las pruebas se ejecutaron el 18-12-2026 en la JVM de este equipo (Robolectric/JUnit 5), con
`flock /tmp/ondara-gradle.lock ./gradlew … --offline --max-workers=1`. No había ningún dispositivo en `adb devices`, así que
no hay pruebas instrumentadas, benchmarks ni mediciones físicas.

## Resultado final

| Módulo | Suites | Pruebas | Fallos |
|---|---:|---:|---:|
| `:core:domain:test` | 21 | — | 0 |
| `:core:designsystem:testDebugUnitTest` | 11 | — | 0 |
| `:core:data:testDebugUnitTest` | 7 | — | 0 |
| `:core:ui:testDebugUnitTest` | 6 | 19 | 0 |
| `:playback:testDebugUnitTest` | 19 | 145 | 0 |
| `:source:resolver:test` | 8 | — | 0 |
| `:feature:home:testDebugUnitTest` | 7 | 54 | 0 |
| `:feature:player:testDebugUnitTest` | 18 | 147 | 0 |
| `:feature:search`, `:feature:library`, `:feature:playlist`, `:feature:album`, `:feature:settings` | 22 | — | 0 |
| `:app:assembleDebug` | — | — | Compila; APK en `app/build/outputs/apk/debug/app-debug.apk` |

## Pruebas nuevas

- **`QueueStartTest` (Codex).** Simula 100.000 arranques aleatorios independientes y otros 100.000 consecutivos con semilla fija. Con diez posiciones, cada una sale entre 9.500 y 10.500 veces. Cubre listas de 0, 1, 2 y 10.000 pistas, y también la carrera A → B → C.
- **`MediaQueueTest` (Codex).** Cubre las ocurrencias con identidad propia (duplicados), el paso normal ↔ aleatorio sin cortar la canción y la ampliación de Flow.
- **`HomePlaybackTest`, `LibraryPlaybackTest`, `PlaylistPlaybackTest` y la prueba de álbum (Codex).**
  - Recientes, Más escuchadas e Historial inician una cola de una canción.
  - Álbum y playlist mantienen su contexto.
  - El aleatorio no envía el índice 0.
- **`PlaybackNetworkTest`, `SharedResolutionTest` y ampliación de `DownloadTransferTest` (Codex).** Comprueban:
  - Clasificación de la red con histéresis.
  - Búfer y precarga por perfil.
  - Backoff con jitter y `Retry-After`.
  - Resoluciones compartidas y su cancelación.
- **`TasteEngineTest` (Claude).** Comprueba:
  - El usuario nuevo tiene un perfil vacío.
  - Lo reciente pesa más que lo antiguo.
  - Una misma canción en Spotify y YouTube Music no cuenta doble.
  - El reinicio del perfil funciona.
  - Un solo salto no cambia el perfil.
  - «No me interesa», lo reciente y las versiones repetidas quedan fuera.
  - MMR no deja tres canciones seguidas del mismo artista.
  - «Menos de este artista» funciona y la razón visible coincide con la señal.
  - Los pesos se renormalizan según el nivel de descubrimiento.

## Pruebas actualizadas por cambios de diseño intencionados

- **`HomeScreenshotTest`.** «Top Picks para ti» pasa a ser «Selecciones para ti».
- **`CupertinoScreenshotScene`.**
  - Ahora usa la píldora flotante.
  - El color de página admite una tolerancia de 2 por canal, porque el material de iOS 26 es translúcido.
- **`SpotifyThemeFrozenTest`.** El verde pasa a ser `#1ED760`.

No se regeneraron las referencias de Roborazzi (`recordRoborazziDebug`). Las capturas nuevas se escriben en
`build/outputs/roborazzi/` y hay que revisarlas a mano antes de aceptarlas.

## Pendiente en dispositivo físico

- Medir el tiempo del toque al primer audio (mediana y p95) en frío, con prefijo y con caché.
- Probar con red limitada (64 kbit/s – 5 Mbit/s y latencias de 100 a 800 ms), con cambios de Wi-Fi a datos y con URL caducadas.
- Comprobar el aleatorio en playlists reales de YouTube Music paginadas.
- Revisar visualmente Cupertino y Spotify en claro y oscuro, en FULL, LIGHT y MINIMAL, en horizontal y con texto ampliado.
- Probar el DAC USB y el modo bit-perfect con calidad Automática desactivada y activada.
