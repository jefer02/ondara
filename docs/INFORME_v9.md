# Ondara v9 · Informe

Base `feat/v8-mochy` @ `42a10dc` (0.3.18). Publicado como Ondara 0.3.19 (3019).
Detalle: [PROGRESO](v9/PROGRESO.md), [personalización](v9/PERSONALIZACION.md), [reproducción y red](v9/OPTIMIZACION_REPRODUCCION.md),
[pruebas](v9/PRUEBAS.md), [Apple Music](v9/REFERENCIAS_APPLE_MUSIC.md), [Spotify](v9/REFERENCIAS_SPOTIFY.md),
[auditoría visual](v9/AUDITORIA_VISUAL.md).

## Errores corregidos y causa raíz

| Error | Causa raíz | Solución |
|---|---|---|
| Recientes y Más escuchado seguían con el resto de la sección | `HomeViewModel.open` filtraba todas las canciones del estante y enviaba la lista entera a `play`. | Recientes, Más escuchadas e Historial usan `playSelectedSong`, una cola de una canción extensible por Flow, igual que Historial y Búsqueda. Álbumes, playlists, Replay y acciones de cola mantienen su contexto. |
| Búsqueda forzaba la radio con Flow apagado | `Open` iniciaba la radio sin mirar el ajuste. | Ahora respeta `ondaraFlow`. |
| El aleatorio empezaba siempre por la primera canción | Los botones enviaban el índice 0 y el controlador lo fijaba como la pista actual antes de aplicar Fisher–Yates, así que la posición 0 nunca entraba en el sorteo. | `QueueShuffler.firstIndex` sortea entre todas las apariciones y evita repetir el inicio anterior. `MediaQueue` instala una sola permutación antes de preparar el reproductor, con el aleatorio nativo de ExoPlayer apagado. |
| Se perdían duplicados al restaurar la cola | La restauración por id y `distinct()` descartaban las apariciones repetidas. | Cada aparición tiene identidad propia. |
| Respuestas tardías sobrescribían selecciones nuevas | No se cancelaban las cargas en curso al elegir otra canción. | `PendingPlayback` cancela las cargas anteriores (páginas, Flow, radio, aleatorio). Con A → B → C rápido gana C. |
| Los primeros bytes se descargaban dos veces | El prefijo validado por `StreamProbe` se descartaba y la reproducción volvía a pedirlo. | Se publica el prefijo íntegro (hasta 4 KiB) tras validar el inicio y el último byte. |

## Novedades

- **Personalización local.**
  - El perfil combina historial con decaimiento temporal, favoritos, playlists e importaciones de YouTube Music y Spotify, y artistas seguidos.
  - Las señales negativas tienen tope: «No me interesa», «Menos de este artista» y saltos tempranos voluntarios.
  - El ranking es híbrido, con pesos renormalizados, diversificación MMR y razones reales para cada recomendación.
  - Inicio tiene dos secciones nuevas: «Canciones que podrían gustarte» y «Joyas olvidadas».
  - Las estaciones se completan con los artistas importados.
  - El Mix Descubrir y Ondara Flow se reordenan con el perfil.
  - Ajustes › Personalización incluye las fuentes, el aprendizaje del historial, el nivel de descubrimiento, actualizar y restablecer.
- **Red adaptativa (Codex).**
  - Seis estados de red con histéresis.
  - Búfer y precarga por perfil, siguiendo el orden real de la cola.
  - Calidad Automática opcional, desactivada por defecto. Nunca se aplica a descargas, servidores, DAC ni rutas limpias.
  - Reintentos con backoff, jitter y `Retry-After`.
  - Resoluciones compartidas y cancelables.
  - Claves de caché estables.
- **Cupertino (iOS 26).**
  - Sin el bloque «¡Gacha por aquí!». Se controla con la capacidad de tema `homeRandomHero`, solo en Cupertino.
  - Píldora de vidrio flotante que se encoge al desplazar.
  - Mini-reproductor en cápsula con artista.
  - Material translúcido (0,72 y saturación 1,5).
  - Portadas con radio de 6 dp, leyendas de 13 sp y 32 dp entre secciones.
  - «Selecciones para ti» de 228 dp de ancho.
  - Reproductor con márgenes de 28 dp y glifos de 40 y 34 dp.
  - Letras de 28/34 en negrita.
  - Spring 200 / 0,9.
- **Spotify (2026).**
  - Mini-reproductor tintado con la portada y progreso blanco.
  - Play blanco de 64 dp.
  - Inicio sin título, con avatar y píldoras de 32 dp en la misma fila (la inactiva en #333333).
  - Accesos de 48 dp, margen de 16 dp y estantes de 150 dp.
  - Detalle con portada centrada a 2/3 del ancho que se encoge al desplazar, y degradado vivo hasta 470 dp.
  - Verde #1ED760.
- **Ajustes.**
  - Grupos reordenados: Cuentas y fuentes, Personalización, Importación, Apariencia, Reproducción, Audio y salida, Descargas y almacenamiento, Copia de seguridad, Privacidad, Ayuda e información y Depuración.
  - Buscador que ignora tildes. No se eliminó ninguna opción.

## Compilación y pruebas

- `:app:assembleDebug` compila. El APK está en `app/build/outputs/apk/debug/app-debug.apk`.
- `detekt` pasa sin incidencias.
- Las pruebas unitarias de todos los módulos modificados pasan. El detalle está en [PRUEBAS](v9/PRUEBAS.md).
- No hay resultados de rendimiento medidos en un dispositivo. Las cifras de [reproducción y red](v9/OPTIMIZACION_REPRODUCCION.md) vienen de simulaciones con reloj virtual.

## Estado de los criterios de aceptación

| Criterio | Estado |
|---|---|
| Recientes y Más escuchado inician una cola de una canción, como Historial | Implementado y verificado con pruebas unitarias; pendiente prueba física |
| Flow continúa cuando está activado | Implementado y verificado (unitarias) |
| El aleatorio no empieza siempre por la primera canción | Implementado y verificado (simulación de 100.000 arranques) |
| Las playlists conservan su orden almacenado | Implementado y verificado (unitarias) |
| Las cuentas vinculadas alimentan las recomendaciones | Implementado con las señales que ya importa la app; no hay historial ni «top» de la API de Spotify |
| Inicio se adapta y tiene variedad | Implementado; pendiente prueba física con datos reales |
| Aprendizaje local y privacidad | Implementado y verificado (unitarias); los perfiles se separan por fuente, no por cuenta |
| Carrusel de la imagen 1 eliminado de Cupertino | Implementado y verificado (prueba de captura) |
| Rediseño de Cupertino y Spotify basado en referencias | Implementado parcialmente (ver auditoría visual); pendiente revisión de capturas |
| Ondara conserva y mejora su identidad | Parcial: no hubo cambios propios del tema Ondara en esta etapa |
| Animaciones respetan FULL, LIGHT y MINIMAL | Las nuevas usan los tokens de movimiento (reducido = snap/tween); pendiente prueba física |
| Ajustes coherente | Implementado |
| Motor de reproducción y precarga optimizados | Implementado; pendientes mediciones físicas |
| Redes lentas | Implementado y verificado en simulación |
| Descargas, locales y audio avanzado intactos | Pruebas existentes en verde; pendiente prueba física de DAC y bit-perfect |
| Migraciones | Sin cambios de esquema. DataStore solo añade campos al final con valores por defecto |
| Proyecto compila y APK generado | Implementado y verificado |

## Limitaciones y pendientes

- **Codex se quedó sin cupo en los dos hilos.** Ningún hilo pudo hacer la revisión cruzada final del trabajo de Claude. Claude integró, compiló y verificó todo el código de Codex con las pruebas, pero esa revisión independiente queda pendiente.
- **Tema Ondara (Mochy), carrusel y reordenación de secciones de Inicio.** Quedan para la siguiente etapa. Las secciones nuevas de recomendaciones sí se añadieron.
- **Cupertino.** Faltan:
  - Las variantes propias de Álbum, Playlist, Artista, Biblioteca y Búsqueda (punto 13 de las referencias).
  - El efecto de borde de desplazamiento en lugar de la cabecera compacta (punto 6).
  - Los tamaños exactos de la píldora (56 dp y margen de 20 dp). Se mantienen 58 y 12 dp porque son constantes globales.
- **Spotify.** Faltan:
  - La barra inferior con degradado y la pestaña «Crear».
  - La Biblioteca con orden y cuadrícula.
  - El fondo del reproductor completo con degradado en lugar de malla.
- **Perfil musical.**
  - Los géneros de MusicBrainz todavía no entran en el perfil.
  - Las cuentas de YouTube Music no se separan entre sí, porque haría falta una migración para guardar la cuenta de origen.
- **Verificación física.** No había dispositivo conectado. Las verificaciones pendientes están en [PRUEBAS](v9/PRUEBAS.md).

## Quién hizo qué

- **Claude.**
  - Dirección e integración.
  - Motor de personalización (`core:domain/taste`, `TasteRepositoryImpl`, Inicio, Flow, menú de canción y Ajustes).
  - Cupertino y Spotify.
  - Reorganización y buscador de Ajustes.
  - Compilación, corrección de pruebas y detekt.
  - Documentación.
- **Codex GPT-6.3 Astra, hilo 1.** Colas, selección individual, aleatorio, `PendingPlayback`, `MediaQueue` y sus pruebas.
- **Codex GPT-6.3 Astra, hilo 2.** `PlaybackNetwork`, resolución compartida, sondeo, recuperación, calidad Automática y sus pruebas.
- **Agentes A y B (Claude).** Investigación de Apple Music (iOS 26) y Spotify (Android 2026) con capturas reales y fuentes citadas.
