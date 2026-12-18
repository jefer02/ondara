# Referencias visuales · tema «Spotify» (v9)

Investigación solo visual, sin tocar código. No se usan logotipos ni recursos de Spotify. Pódcast,
audiolibros, vídeo y Jam quedan fuera porque Ondara no los tiene.

> **Ojo:** `docs/TEMA-SPOTIFY.md` (Regla 2) **congela** el aspecto del tema. Cualquier cambio de
> la §4 necesita la aprobación del dueño, actualizar `SpotifyThemeFrozenTest` y adjuntar capturas
> del antes y el después en el PR.

## 1. Generación de referencia

**Spotify para Android, finales de 2026.** Se toma como referencia porque es la generación más reciente
con imágenes oficiales:

| Id | Fuente | Qué aporta |
|---|---|---|
| **P** | [Ficha de Google Play](https://play.google.com/store/apps/details?id=com.spotify.music) (actualizada el 15 dic 2026), capturas 1–8 | Búsqueda, playlist, letras, reproductor, cola |
| **N1** | [Newsroom, 12 nov 2026: «Home feed updates»](https://newsroom.spotify.com/2026-11-12/home-feed-updates/), GIFs `Spotify_Love_Slide03/04` | Inicio (píldoras, 2×4, estantes), hoja de menú, minirreproductor y barra inferior |
| N2 | [Newsroom, 8 mar 2023: nuevo Inicio](https://newsroom.spotify.com/2023-03-08/new-home-page-scroll-clips-previews/) | Contexto histórico. Generación anterior, **no** se usa para medir |
| AA1 | [Android Authority, may 2025](https://www.androidauthority.com/spotify-new-features-free-premium-3555475/) | La Biblioteca pasa a ser la 3.ª pestaña, aparece el botón «+ Crear» y la cola se abre desde el icono de tres líneas del reproductor, con aleatorio, repetir y temporizador |
| 9G26 | [9to5Google, 28 may 2026](https://9to5google.com/2026/05/28/spotify-app-for-android-adding-playlist-folders-reshuffle-and-more/) | Carpetas desde «+», selección múltiple en cola y playlist, botón «Reshuffle» |
| AA2 | [Android Authority, 16 dic 2026](https://www.androidauthority.com/spotify-full-screen-lyrics-playback-controls-3747233/) | En letras a pantalla completa hoy solo hay pausa y barra de progreso; está en prueba añadir anterior y siguiente (v9.2.12) |
| 9G21 | [9to5Google, 2021: minirreproductor](https://9to5google.com/2021/07/28/spotify-miniplayer-android-test/) | Minirreproductor flotante con esquinas redondeadas, color sacado de la portada y progreso abajo |
| SC | [Comunidad Spotify: nueva Biblioteca](https://community.spotify.com/t5/Your-Library/New-Your-Library-view-iOS-amp-Android/td-p/5196161) | Vista de cuadrícula, filtros arriba y orden (Recientes, Añadidos recientemente, Alfabético, Creador) recordado por filtro |

**Método de medición.** Leí píxeles con ffmpeg sobre las imágenes P y N1. Para pasar a dp supuse un
ancho lógico de **393 dp**; con 412 dp las cifras suben un 5 % aproximadamente. Las capturas son de
marketing (renders de móvil), así que los colores de los GIF están cuantizados.
**M** = medido sobre la imagen citada · **E** = estimación visual · **—** = sin fuente, no se propone valor.

## 2. Datos por pantalla

### Inicio (N1 Slide03/04, fotograma a 1,2 s)
| Elemento | Valor | Tipo |
|---|---|---|
| Cabecera | Avatar ≈32 dp y píldoras **en la misma fila**. **Sin título «Inicio»** | M |
| Píldora | Alto ≈32 dp, radio completo, separación ≈8 dp. Inactiva `#333333`, activa verde con texto negro | M |
| Margen lateral | ≈16 dp (20 px sobre una pantalla de 513 px) | M |
| Accesos 2×4 | Mosaico de ≈48 dp de alto (64 px; 48–52 dp según el ancho supuesto). Separación de 8 dp en ambos ejes. Fondo `#232323`. Portada cuadrada a sangre a la izquierda, texto en negrita de ~13 sp en 2 líneas, radio ≈4 dp | M (radio E) |
| Bajo la cuadrícula | Campo en píldora de ≈40 dp, `#292929` (funciones de IA, se omite en Ondara) | M |
| Estante «Recientes» | Título en negrita (~20–22 sp) con «Mostrar todo» gris (~14 sp) a la derecha. Artistas en círculo de ≈104 dp | E |
| Tarjeta de estante | ≈150 dp de lado, radio ≈4 dp, título debajo | E |
| Fondo | `#121212` (en el GIF sale `#111111`) | M |

### Minirreproductor y barra inferior (N1 Slide04)
| Elemento | Valor | Tipo |
|---|---|---|
| Mini | Flota a ≈8 dp de los bordes, alto ≈62 dp, radio ≈6–8 dp. **Fondo de color sólido sacado de la portada** (`#596467` en el ejemplo) | M (radio E) |
| Portada en el mini | ≈44 dp, radio ≈4 dp | M |
| Progreso | 2 dp en el borde inferior, con margen interior. **Relleno blanco** sobre pista blanca semitransparente (`#747B7D` sobre el tinte) | M |
| Acciones | Dispositivos y reproducir, ambos en blanco | M |
| Barra inferior | Inicio · Buscar · Tu biblioteca · **Crear (+)**. Fondo en **degradado** de transparente a `#121212` (a media altura de la barra sale `#24211D`). Iconos de ~24 dp, etiqueta de ~11 sp | M / AA1 |

### Playlist o álbum (P captura 7, «Easy Vibes»)
| Elemento | Valor | Tipo |
|---|---|---|
| Portada | **Centrada**, ≈262 dp (unas 2/3 del ancho), con sombra | M |
| Degradado | Color de la portada **saturado** arriba (`#D235C5`) que se oscurece a `#121212` hacia los 470 dp (`#7A2673`, `#3B1A38`, `#191318`) | M |
| Texto | Título de ~24 sp en negrita alineado a la izquierda bajo la portada. Fila del autor con avatar de ~24 dp. Duración con icono de globo | E |
| Fila de acciones | Miniatura de portada, descarga (verde si está descargada), añadir, ⋮ … aleatorio y **play verde de ≈42–46 dp** | M |
| Verde | **`#1ED760`**, medido en el botón | M |
| Píldoras de lista propia | Añadir · Editar · Ordenar: alto ≈32 dp, `#2A2A2A`, radio completo | M |
| Fila de canción | Portada de ≈50 dp. Título de ~16 sp, en **verde** si suena. Artista de ~14 sp gris. ⋮ a la derecha | M |

### Reproductor completo (P captura 6)
| Elemento | Valor | Tipo |
|---|---|---|
| Play/pausa | **Círculo blanco** de ≈64–68 dp con glifo negro | M |
| Progreso | Pista de ≈4 dp (`#2A2A2A` en la captura), relleno blanco, pulgar blanco de ≈12 dp. Tiempos de ~12 sp debajo | M |
| Título y artista | Título de ~22–24 sp en negrita y artista de ~16 sp gris, alineados a la izquierda. Botón «+» circular de ≈32 dp a la derecha (se vuelve ✓ verde) | M |
| Controles | Aleatorio · anterior · play · siguiente · repetir, sin borde. Iconos de ~28–32 dp | E |
| Fondo | Degradado vertical del color de la portada hacia `#121212`, sin desenfoque | E (P2/P7) |

### Letras, cola y hojas
| Pantalla | Valor | Fuente / tipo |
|---|---|---|
| Letras | Tarjeta o pantalla de **color sólido sacado de la portada** (`#714B0F` en el ejemplo). Líneas de ~22–24 sp en negrita: las cantadas en blanco y las próximas oscuras. A pantalla completa solo hay pausa y barra de progreso | P captura 3 (M color) · AA2 |
| Cola | Título «Cola», «Reproduciendo de …». La actual en **verde** con ecualizador. Asas ≡ a la derecha. Controles aleatorio, repetir y temporizador. Botón «Reshuffle» y selección múltiple | P captura 8 · AA1 · 9G26 |
| Hoja de menú | Hoja `#282828` aprox. con asa, cabecera de portada de ≈48 dp, título y tipo, separador y filas con icono de contorno de 24 dp y texto de ~16 sp | N1 Slide03 (E) |
| Búsqueda | Título «Buscar», avatar y cámara. Campo **blanco** de ≈44–46 dp, radio ≈6 dp, texto negro «¿Qué quieres escuchar?». Tarjetas de categoría en 2 columnas con portada girada | P captura 1 (la zona de tarjetas está ampliada en el render: sin medir) |
| Biblioteca | Filtros en píldora, fila de orden («Recientes») con conmutador lista/cuadrícula a la derecha, orden recordado por filtro | SC (E, generación 2021+) |
| Artista | — No encontré capturas oficiales recientes. No propongo valores | — |
| Animaciones (favorito, cambio de filtro, apertura del reproductor) | — Ninguna fuente documenta duraciones ni curvas. No propongo valores | — |

## 3. Estado actual de Ondara (resumen)

| Pieza | Hoy |
|---|---|
| `spotify.json` | accent `#1DB954`, surface `#181818`, surfaceHigh `#242424`, onMuted `#A7A7A7`, radios 4/6/10, Inter 700 |
| `HomeSpotify.kt` | Título «Inicio» de 26 sp junto al avatar, píldoras debajo. Mosaicos de **56 dp**. Margen de 20 dp (`spacing.screen`). Tarjetas de estante de 132 dp. Títulos de sección de 23 sp |
| `SpotifyChrome.kt` | `SpotifyChip` con relleno de 16/8 dp e inactiva en `surfaceHigh`. `SpotifyPlayButton` de 56 dp. `SpotifyBottomBar` con fondo **sólido** |
| `MiniPlayer.kt` (Spotify) | Alto de 62 dp, radio de 10 dp, fondo en **degradado surfaceHigh→background** y progreso **verde** de 2 dp |
| `SpotifyDetail.kt` | Portada de **128 dp a la izquierda** del título. Degradado `artworkTop→background` en 1200 px. La barra superior se oscurece al 96 % pasados 240 px |
| `FullPlayer.kt` / `PlayerControls.kt` | Fondo de malla atenuada (`dim 0.35`, blur 0). Play **verde** de 76 dp (`touch + xxl`) |
| `LibrarySpotify.kt` | «Tu biblioteca» de 28 sp en su propia línea. Sin fila de orden ni cuadrícula |
| `Search.kt` | Campo blanco ✓. Tarjeta de categoría con proporción 1,45 y radio 6 |

## 4. Las 15 diferencias más importantes (por impacto)

| # | Diferencia | Cambio propuesto (archivo → valor) | Base |
|---|---|---|---|
| 1 | El minirreproductor no toma el color de la portada | `core/ui/.../MiniPlayer.kt` (~L130): cambiar `Brush.verticalGradient(surfaceHigh, background)` por `background(rememberImmersiveColors(song.thumbnailUrl).artworkTop` oscurecido, con luminancia ≤ 0,25) | N1 M · 9G21 |
| 2 | El progreso del mini es verde | `MiniPlayer.kt` (~L134): `drawRect(Color.White, …)` más una pista `Color.White.copy(alpha = .3f)` y margen de 8 dp a cada lado | N1 M |
| 3 | El play del reproductor es verde y de 76 dp | `feature/player/.../PlayerControls.kt:82-84`: con `spotifyChrome`, `size = 64.dp`, `container = Color.White`, `content = Color.Black` | P6 M |
| 4 | El fondo del reproductor es una malla | `FullPlayer.kt` `PlayerBackdrop` (IMMERSIVE): con `spotifyChrome`, `Brush.verticalGradient(artworkTop, #121212)` sin malla | P6/P7 E |
| 5 | Inicio muestra el título «Inicio» | `HomeSpotify.kt` en la cabecera: quitar el `Text("Inicio")` y poner avatar de 32 dp y `LazyRow` de píldoras en la **misma fila** | N1 M |
| 6 | Los accesos 2×4 son demasiado altos | `HomeSpotify.kt` `SpotifyHomeTile`: `.height(48.dp)`, portada de `48.dp` y `sizePx = 144`. El esqueleto de carga también a 48 dp | N1 M |
| 7 | El margen lateral es de 20 dp | `SpotifyChrome.kt`: nuevo `val SpotifyGutter = 16.dp`, aplicado en `HomeSpotify`, `LibrarySpotify`, `SpotifyDetail`, `SpotifyRows` y `SpotifySectionTitle` en lugar de `spacing.screen` | N1/P7 M |
| 8 | Las píldoras son altas y la inactiva es muy oscura | `SpotifyChip`: `.height(32.dp)`, relleno horizontal de 14 dp y vertical de 0, texto de 13 sp `Medium`, inactiva `Color(0xFF333333)` | N1 M |
| 9 | El verde es el antiguo | `spotify.json` → `"accent": "#1ED760"` | P7 M |
| 10 | La cabecera de detalle pone la portada a la izquierda | `core/ui/.../SpotifyDetail.kt:90-100`: portada **centrada** de `fillMaxWidth(0.66f)` (≈260 dp) con `aspectRatio(1f)`, y debajo título de 24 sp en negrita, autor y meta. `padding(top = status + 56.dp)` | P7 M |
| 11 | El botón de play del detalle es de 56 dp | `SpotifyPlayButton(size = 48.dp)` en Playlist, Album y Artist. Aleatorio justo a su izquierda; miniatura, descarga, + y ⋮ alineados a la izquierda | P7 M |
| 12 | La barra inferior es sólida y no tiene «Crear» | `SpotifyBottomBar`: `background(Brush.verticalGradient(Transparent, #121212 al 95 %))` y 4.ª pestaña «Crear» que abre la hoja de nueva playlist y carpeta (ya existe `creating` en `MainActivity`) | N1 M · AA1 |
| 13 | A la Biblioteca le faltan la fila de orden y la cuadrícula | `LibrarySpotify.kt`: título «Tu biblioteca» en la fila del avatar (22 sp en negrita), fila «⇅ Recientes» y conmutador lista/cuadrícula (cuadrícula de 3 columnas) con orden guardado por `SpotifyShelf` | SC E |
| 14 | El degradado del detalle es apagado | `SpotifyDetail.kt:74`: usar el color de la portada **sin atenuar** arriba y `endY ≈ 470.dp.toPx()`, con interpolación de 3 paradas (`0f to top`, `.45f to top·0.5`, `1f to #121212`) | P7 M |
| 15 | Las tarjetas de estante y los títulos de sección no coinciden | `HomeSpotify.kt` `MusicCard(size = 150.dp)`. `SpotifySectionTitle` a 22 sp con parámetro opcional `action = "Mostrar todo"` (14 sp, `onMuted`) | N1 E |

Otros cambios menores que quedan fuera de la lista: letras con fondo sólido del color de la portada
(P3), canción actual en verde con ecualizador en la cola (P8), pulgar blanco de 12 dp en el
progreso del reproductor (P6) y proporción de la tarjeta de categoría (sin medir).

## 5. Lo que no se pudo verificar

- **Artista** y **hojas de menú** en detalle: no hay capturas oficiales actuales. Los valores marcados con E son aproximados.
- **Animaciones**: ninguna fuente pública da duraciones ni curvas. No se proponen cambios en `motion` de `spotify.json`.
- **Tipografía**: Spotify usa su tipografía propia. Ondara mantiene **Inter**, que es libre; solo se ajustan tamaños y pesos.
- La escala dp depende del ancho supuesto (393 o 412 dp). Las proporciones (2/3 del ancho, 8 dp de separación) son más fiables que los valores absolutos.
