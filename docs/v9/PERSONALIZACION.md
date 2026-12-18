# Ondara v9 · Personalización

Todo se calcula en el dispositivo. No hay backend, telemetría ni servicios de IA. Ningún dato del historial sale del teléfono.

## Piezas

| Pieza | Módulo | Función |
|---|---|---|
| `TasteProfile`, `TasteFeedback`, `PersonalizationSettings`, `RecommendedSong` | `core:model` (`Taste.kt`) | Modelos. |
| `TasteProfileBuilder` | `core:domain/taste` | Construye el perfil. Es una función pura y determinista. |
| `RecommendationRanker` | `core:domain/taste` | Puntúa las candidatas y diversifica con MMR. |
| `TasteRepository` / `TasteRepositoryImpl` | `core:domain` / `core:data` | Lee Room y DataStore, cachea el perfil 10 min y guarda las señales en `page_cache` (`taste_feedback_v1`). No migra el esquema. |
| `LibraryDao.playEvents`, `librarySongsBySource` | `core:database` | Escuchas con su instante y canciones de playlists con su fuente, en una consulta cada una. No hay N+1 ni cambio de esquema. |

## Señales

- **Historial.** Cada escucha pesa `exp(-edad·ln2/vida_media)`. El largo plazo usa 120 días y el corto plazo 7. Las repeticiones se amortiguan con `ln(1+x)`.
- **Biblioteca.** Favoritos pesan 1. Las «Canciones que te gustan» de Spotify (`remoteId = liked`) también pesan 1. Las playlists propias e importadas pesan 0,5. Cada canción toma el **máximo** entre fuentes, de modo que la misma canción en YouTube Music y en Spotify no cuenta doble. La identidad es título y artista normalizados (`songKey`).
- **Artistas guardados y álbumes guardados.** Suman 1,5 al artista. Aquí entran los artistas seguidos de Spotify, que `Sync` guarda.
- **Señales negativas.**
  - «No me interesa» excluye la canción y sus versiones.
  - «Menos de este artista» multiplica su afinidad por 0,25 y su puntuación por 0,2.
  - Un salto temprano voluntario cuenta como señal débil. Solo vale el «siguiente» pulsado en los primeros 30 s de una pista de más de 60 s que sonaba sin error. La penalización tiene tope y un solo salto no cambia la afinidad.
  - Los errores, la pérdida de red, el avance automático y los cambios de salida no generan señal.
- **«Más contenido similar».** Suma 2 al artista.
- **Restablecer perfil.** Guarda `resetAt`. Lo escuchado antes de esa fecha deja de contar, pero no se borra nada.

## Clasificación

Pesos iniciales: artista 25 %, relacionadas 20 %, recientes 15 %, género 10 %, biblioteca 10 %, contexto 10 %, descubrimiento 5 % y novedades 5 %. Las señales sin datos se anulan y el resto se reescala para sumar 1. El nivel de descubrimiento multiplica su peso por 0,4, 1 o 3.

Filtros:
- Canciones locales.
- «No me interesa».
- Escuchadas hace muy poco (las últimas 40).
- Versiones repetidas por identidad.

La deduplicación solo afecta a las recomendaciones. Las playlists del usuario no se tocan.

La diversificación usa MMR voraz con λ entre 0,6 y 0,85 según el nivel. Además, no se permiten más de dos canciones seguidas del mismo artista. Coste: O(n) para puntuar y O(k·n) para seleccionar.

**Razón visible.** Corresponde a la señal que más aportó, por ejemplo «Porque escuchaste a X», «Basado en tus favoritos», «Similar a tus últimas canciones» o «Descubre algo nuevo».

**Géneros.** `GenreResolver` (MusicBrainz) ya existe, pero el perfil todavía no lo usa para evitar peticiones al construirlo. Por eso el peso de género queda anulado y se reparte entre las demás señales.

## Superficies

- **Inicio.** Hay dos secciones nuevas en los tres layouts (genérico/Cupertino, Mochy y Spotify):
  - «Canciones que podrían gustarte»: relacionadas de dos semillas reales y canciones populares de los artistas del perfil, clasificadas.
  - «Joyas olvidadas»: canciones con 3 o más escuchas en el último año que no suenan desde hace 30 días.
- **Estaciones y «Porque escuchaste…».** Se completan con los artistas del perfil cuando hay poco historial. Esto beneficia sobre todo a quien acaba de importar Spotify o YouTube Music.
- **Cachés.** Inicio se recalcula si cambian las señales (`feedbackVersion`).
- **Mix Descubrir.** Se reordena con el nivel de descubrimiento alto.
- **Ondara Flow.** `BuildFlowQueueUseCase` reordena las candidatas con el perfil. El reparto es de unos 60 % sesión, 25 % perfil y 15 % descubrimiento. Se mantiene el bloqueo de lo reciente y de las versiones.
- **Menú de canción.** Incluye «Recomendar más contenido similar», «No me interesa» y «Recomendar menos a X».
- **Ajustes › Personalización.**
  - Aprender del historial.
  - Usar la biblioteca de YouTube Music.
  - Usar la biblioteca de Spotify.
  - Nivel de descubrimiento.
  - Actualizar recomendaciones.
  - Restablecer el perfil, con confirmación.

## Limitaciones reales

- **Spotify.** Solo aporta lo que la importación ya guarda: canciones guardadas, playlists y artistas seguidos (PKCE). Ondara no lee de su API el historial ni los «top» de Spotify, ni sus recomendaciones internas.
- **YouTube Music.** Aporta Me gusta, playlists y suscripciones a través de la importación existente. El historial remoto de YouTube Music no se usa.
- **Varias cuentas.** Las importaciones de distintas cuentas de YouTube Music comparten la biblioteca local. El perfil distingue solo fuentes (YouTube, Spotify, Ondara), no cuentas. Separarlas requiere guardar la cuenta de origen en `playlists`, lo que implica una migración pendiente.
- **Sin dispositivo.** Ninguna medición de calidad de recomendaciones se hizo en un dispositivo. Las pruebas son unitarias (`TasteEngineTest`).
