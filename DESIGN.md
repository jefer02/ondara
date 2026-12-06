# DESIGN.md — Sistema de diseño de Ondara

Todo vive en `:core:designsystem`. Ninguna pantalla usa valores sueltos ni componentes de Material 3.

## Principios

1. **Identidad propia**: tipografía con carácter, mucho aire, jerarquía fuerte.
2. **La portada manda**: `LocalArtworkPalette` lleva los colores de la carátula a fondos y, en el tema Dinámico, a toda la paleta.
3. **Profundidad con materiales**: capas de vidrio con blur y tinte; nunca sombras grises.
4. **Movimiento físico**: springs, no `tween` lineal; todo respeta "reducir animaciones".
5. **Prohibido**: `TopAppBar`, `Card` de M3, FAB, spinners, ripple.

## Tokens

Acceso: `OndaraTheme.colors / type / shapes / spacing / motion / materials / spec / artwork`.

| Grupo | Tokens |
|---|---|
| `OndaraColors` | `background`, `surface`, `surfaceHigh`, `onBackground`, `onMuted`, `accent`, `onAccent`, `outline`, `error`, `isDark`, `scrim`; bloques *bento*: `blockPrimary`, `blockLight`, `blockMuted`, `onBlock`, `onBlockMuted` (derivados de la paleta si el tema no los define; el texto se fuerza a AA) |
| `OndaraTypography` | `hero` 40 · `display` 30 · `title` 21 · `headline` 17 · `body` 15 · `bodyStrong` · `caption` 13 · `label` 12 · `mono` 12 · `monoLarge` 24 · `lyric` 26 · `largeTitle` 34 (título de pestaña) · `code` 14 (hex, siempre monoespaciada) (sp, × `scale`) |
| `OndaraShapes` | `small`, `medium`, `large`, `artwork`, `control` (píldora o esquina), opción *squircle* |
| `OndaraSpacing` | rejilla de 4 dp: `xxs 2 · xs 4 · sm 8 · md 12 · lg 16 · xl 20 · xxl 28 · huge 40`, `screen 20`, `touch 48` |
| `OndaraMotion` | `stiffness`, `dampingRatio`, `fastMs`, `mediumMs`, `slowMs`, `pressScale`, `staggerMs`, `reduced` |
| `OndaraMaterials` | `blur`, `surfaceOpacity`, `saturation`, `hairline`, `noise` |

El espaciado es constante entre temas para que los layouts no salten al cambiar de tema.

## Motor de temas

`ThemeSpec` (`theme/ThemeSpec.kt`) es Kotlin puro y serializable:

```
id, name, description
colors      { mode: DARK|LIGHT|SYSTEM, dynamic, dark: Palette, light: Palette? }
typography  { display, body, mono: GROTESK|INTER|MONO|DOT|SERIF|WIDE|ROUNDED|NUNITO, pesos, scale, displayTracking, uppercaseLabels }
shapes      { small, medium, large, artwork, squircle, pillControls }
materials   { blur, surfaceOpacity, saturation, hairline, noise }
motion      { stiffness, dampingRatio, fastMs, mediumMs, slowMs, pressScale, staggerMs }
playerLayout  ARTWORK_HERO | IMMERSIVE | MINIMAL | VINYL | BENTO | CINEMATIC
icons         STROKE | HAND_DRAWN
ditherArtwork (portadas tramadas a dos tonos)
navigation    FLOATING_GLASS_PILL | BOTTOM_BAR | SIDE_RAIL
background    SOLID | MESH_GRADIENT | BLURRED_ART
list          PLAIN | SEPARATORS | CARDS
largeTitles, accentPulse, grain
```

- Los temas incluidos están en `src/main/assets/themes/<id>.json`; los del usuario en `files/themes/`.
  **Añadir un tema = añadir un JSON.** `ThemeStore` los carga, valida, guarda, importa y exporta.
- `OndaraTheme(spec, artwork)` resuelve los tokens y los expone por `CompositionLocal`.
- Paleta dinámica: `ColorMath.paletteFrom(dominant, vibrant)` deriva los 8 colores y fuerza AA.
- **Contraste**: `ThemeSpecTest` falla si cualquier paleta de cualquier tema baja de 4.5:1, y prueba
  2000 portadas aleatorias contra la derivación dinámica.

## Temas incluidos

| Tema | Color | Tipografía | Formas | Navegación | Reproductor | Fondo | Rasgo |
|---|---|---|---|---|---|---|---|
| **Ondara** | negro `#000000` (superficies `#1C1C1E`/`#2C2C2E`) + coral `#FF6B57` | Space Grotesk / Inter | redondas 12–30, píldoras | píldora de vidrio flotante | `MOCHY` | sólido | por defecto |
| **Cupertino** | blanco/negro según sistema + rojo-rosado | Inter 800 | *squircle* | barra inferior de vidrio | `IMMERSIVE` | portada difuminada | títulos grandes que colapsan, separadores finos |
| **Mono** | negro/blanco + rojo `#FF3B30` | Doto (matriz de puntos) | 2–6 dp, sin blur | riel lateral | `MINIMAL` | sólido | etiquetas en mayúsculas, springs secos |
| **Vinilo** | marrón cálido + ámbar | Fraunces (serif) | 8–22 | barra inferior | `VINYL` (disco que gira) | sólido + grano | filas en tarjetas |
| **Neón** | negro AMOLED + cian | Unbounded | 6–12 | píldora | `ARTWORK_HERO` con halo | sólido | acentos que laten con el audio |
| **Dinámico** | toda la paleta sale de la portada | Space Grotesk | *squircle* 14–34 | píldora | `IMMERSIVE` | mesh gradient | transición de paleta en 800 ms |
| **Tinta** | azul tinta `#06080F` + lavanda `#B4B7C9` / `#E9EAFF`, sin colores saturados | Fredoka / Nunito / JetBrains Mono | 14–28, bloques bento | píldora **sólida** con borde 1 dp | `BENTO` | sólido | mate (sin vidrio ni blur), iconos dibujados a mano, portadas tramadas Bayer 4×4 |
| **Spotify** | negro `#121212` (superficies `#181818`/`#242424`) + verde `#1DB954` | Inter | 4–10, esquinas rectas | barra inferior | `IMMERSIVE` | sólido | paleta de la app de Spotify, listas planas y píldoras de control |

### Tema Tinta

| Token | Valor |
|---|---|
| Fondo | `#06080F` |
| Superficie / contenedores | `#1A1A1F` (`surfaceHigh` `#2B2D3A`) |
| Bloque primario / claro / apagado | `#B4B7C9` / `#E9EAFF` / `#50556B` |
| Texto sobre bloques claros | `#0D1030`; sobre el bloque apagado, `#E9EAFF` |
| Texto sobre oscuro | `#B4B7C9`; secundario `#8E93AB` |
| Acento / borde | `#E9EAFF` / `#50556B` |

El secundario pedido (`#6B7088`) da 4,1:1 sobre el fondo y 3,5:1 sobre la superficie: no llega a AA, así que
se aclaró a `#8E93AB` (5,7:1 sobre la superficie). El texto tinta sobre el bloque apagado tampoco llegaba
(2,5:1) y por eso ese bloque usa texto claro. `ThemeSpecTest` verifica todas las combinaciones.

- **Materiales**: `blur = 0` → `GlassSurface` es opaca con borde fino; barra y mini-reproductor son píldoras `#1A1A1F` con borde `#50556B`.
- **Iconos**: `icons = HAND_DRAWN`; `Icon()` sustituye por nombre los de navegación y reproducción por `HandDrawnIcons` (trazo 2,6 px, curvas a pulso).
- **Portadas**: `ditherArtwork = true`; `Artwork` aplica `Modifier.twoToneDither` (tinta + lavanda) y la portada que suena vuelve a color en 300 ms.
- **Movimiento** "de papel": `dampingRatio 0.95`, `pressScale 0.98`, stagger 40 ms, sin escalados grandes.

## Componentes

`component/Basics.kt` — `Text`, `Label`, `Surface`, `GlassSurface`, `SquircleShape`, `Modifier.pressable`, `Haptics`.
`component/Controls.kt` — `OndaraButton` (FILLED/TONAL/GHOST), `OndaraIconButton`, `OndaraChip`, `OndaraSwitch`,
`OndaraSlider`, `OndaraValueSlider`, `OndaraTextField`, `Skeleton`, `Hairline`, `SettingRow`, `SectionTitle`, `Modifier.staggeredEntry`.
`component/Layout.kt` — `ScreenScaffold` (título grande que colapsa + velo de vidrio), `ChromeState`, `OndaraNavigation` (3 estilos), `OndaraSheet`, `GlassOverlaySheet`, `OndaraDialog`, `OndaraBackground`, `EmptyState`.
`component/Immersive.kt` — `ImmersiveHeroScaffold`, `GlassIconButton`, `GlassPillButton`, `GlassCard`, `BottomFade`.
`component/Effects.kt` — `PlayPauseButton` (morphing), `MeshGradientBackground` (AGSL), `Modifier.grain`, `Modifier.twoToneDither` (Bayer 4×4), `ThemeTransitionHost`.
`component/ProgressiveBlur.kt` (v5) — `Modifier.progressiveBottomBlur` (RenderEffect con máscara en degradado, API 31+) y `ProgressiveBottomScrim` (velo del color dominante para temas mate y API < 31).
`component/Snackbar.kt` (v5) — `OndaraSnackbarState`, `OndaraSnackbarHost`, `LocalSnackbar`: píldora de vidrio inferior, un mensaje a la vez, acción en color de acento, 4 s, región *live* educada.
`icon/OndaraIcons.kt` — 57 iconos propios de trazo (v5: `Headphones`, `Speaker`). `icon/HandDrawnIcons.kt` — set dibujado a mano + caritas de estado de ánimo.
`Showcase.kt` — catálogo vivo; base de los screenshot tests (`build/outputs/roborazzi/showcase_<tema>.png`).

`:core:ui` añade los compuestos: `Artwork`, `SongRow`, `MusicCard`, `Shelf`, `MusicItemRow`,
`ParallaxHeader`, `DetailScaffold`, `SongMenuSheet`, `PlaylistPickerSheet`, `PlayingBars`, y en v2
`ImmersiveDetail`, `TopPickCard`, `MixCover`, `PlaylistCover`, `SourceBadge`, `Avatar`, `AvatarButton`, `Carousel`.
En v5, `SwipeToQueue` + `LocalSongSwipe`: deslizar a la derecha descubre un panel del color de acento con el
icono de la cola. Al pasar el 30 % del ancho hay háptica y el icono crece; al soltar, la fila vuelve con un spring.

### Ecualizador (v5)
- **Curva de respuesta** (`feature/settings/ResponseCurveView.kt`):
  - Superficie `surface` con esquinas `large`, 200 dp de alto.
  - Rejilla al 18 % de `onMuted`, con marcas de 50 Hz a 10 kHz y de ±12 dB.
  - Trazo de acento de 2,5 dp con relleno en degradado vertical (32 % → 4 %) hasta la línea de 0 dB.
  - Las curvas nuevas se interpolan durante 180 ms (`motion.reduced` → instantáneo).
  - Los puntos paramétricos miden 6 dp y crecen a 9 dp, con un anillo `background` al seleccionarlos.
  - Con el EQ apagado o en bypass, todo baja al 40 %.
- **Pestañas Simple / Gráfico / Paramétrico**: control segmentado sobre `surface`; la activa usa `surfaceHigh`.
- **Gráfico**: 10 deslizadores verticales dibujados a mano (pista de 4 dp, relleno de acento desde 0 dB y botón
  de 8 dp), en pasos de 0,5 dB, con háptica al pasar por 0 y `setProgress` para lectores de pantalla.
- **«Original»**: píldora en la barra superior. Mientras se mantiene presionada se ilumina en acento y se escucha
  sin efectos.
- **Encabezado**: interruptor general con estado («Activado» o «Desactivado») y tarjeta de la salida (icono
  según el tipo, nombre, «Perfil: …») con el botón tonal AutoEQ.
- **Textos**: ningún preset ni texto propio usa marcas de terceros.

## Estructura de navegación (v2)

- **Barra inferior** (`FLOATING_GLASS_PILL`): una píldora de vidrio con 4 pestañas —Inicio, Novedades, Radio,
  Biblioteca— y un círculo de vidrio aparte para Buscar. El mini-reproductor es una tercera píldora, más
  delgada (56 dp), encima. Al bajar más de 28 dp (`ChromeState`), la píldora se encoge al icono de la pestaña
  activa y el mini-reproductor baja a su lado; al subir o tocarla, se expande. Un resaltado redondeado se desliza
  entre pestañas. En `BOTTOM_BAR` y `SIDE_RAIL`, Buscar es un quinto destino.
  **v3**: el ancho de cada pestaña es proporcional a la medida de su etiqueta (mínimo 48 dp) y la etiqueta nunca
  se corta con elipsis: si no cabe (fuente del sistema grande) baja en pasos de 0,25 sp hasta 7 sp
  (`NavigationLabel`). "Novedades" se lee completa al 130 %.
- **Encabezado**: título grande en negrita que colapsa a una barra pequeña de vidrio; a la derecha solo el
  avatar (punto de acento si no hay cuentas), que abre la **hoja de Cuenta** (`GlassOverlaySheet`: perfil, cuentas
  conectadas, Temas, Ajustes, Descargas, Acerca de, y el pie "Ondara · por Jeferson Manuel Morillo Vallejo").
  **v3**: al colapsar, el saludo se desvanece con la altura real del bloque y se recorta por la parte que entra
  bajo la barra; la barra usa tinte del 92 % del fondo (sin texto fantasma), también en temas mate.
  **v4**: Ajustes, Temas, Perfil y Acerca de cubren el área de las pestañas. Volver restaura la pestaña
  de origen. Tocar Inicio vuelve a su raíz y desplaza su lista al comienzo.
- **Velos**: bajo la barra de estado, vidrio con desenfoque progresivo en cuanto hay scroll; abajo, `BottomFade`
  detrás de la barra y el mini-reproductor. Las listas reservan `LocalBottomInset` (barra + mini + márgenes).
- **Inicio**: saludo → banner "Conecta tus cuentas" → Top Picks → Escuchado recientemente → Hecho para ti →
  Tus playlists de YouTube y Spotify → Estados de ánimo → Lanzamientos recientes → Estaciones → Tu Replay.
- **Novedades**: lanzamientos, listas de éxitos, vídeos populares, géneros. **Radio**: Ondara Flow + radios.
- **Biblioteca**: fijados 3×2 → categorías → filtro de origen → agregado recientemente.
- **Buscar**: campo de vidrio + cuadrícula de categorías con carátula real y velo del tema; sugerencias y
  resultados por tipo. En "Todo": Resultado principal (siempre la canción, no el vídeo) → Canciones → Álbumes →
  Artistas → Playlists → Vídeos.
- **Portadas de mix (v3)**: nada de degradados por *hash*. `MixCover` = carátula principal grande + 2–3 carátulas
  menores giradas (pila de discos) sobre la principal muy desenfocada, grano, viñeta, "Mix · Ondara" y el nombre
  en la tipografía display. En Tinta: fondo mate y tramado. Mientras cargan, `Skeleton`. **Cada tarjeta muestra su
  nombre una sola vez**: el de un mix va dentro de la portada y debajo el subtítulo "25 canciones · A, B, C…"; en
  Top Picks, el motivo ("Porque escuchaste X", nunca igual al título) y el nombre en la franja del color dominante
  apagado de la carátula.

## Páginas inmersivas (Artista, Álbum, Playlist)

`ImmersiveHeroScaffold`: imagen a sangre bajo la barra de estado (55 % del alto); mitad inferior con
`HazeProgressive.verticalGradient` (0 → blur de 44 dp) fundida con el color dominante, que es el fondo de toda la
página (`rememberImmersiveColors`: dominante mezclado con el fondo del tema, texto forzado a AA); nombre
centrado, etiqueta de vidrio opcional, fila de `GlassIconButton` (ℹ, ▶ blanco, ☆) o píldoras Reproducir/Aleatorio;
botones flotantes arriba con vidrio blanco o negro al 60 %, según el dominante de la franja de portada que
hay debajo. La fila de canción usa un menú transparente en el mismo tono secundario que sus metadatos.
Durante el scroll, el contenido del héroe sube con parallax y se desvanece, recortado debajo de la barra
superior. La barra compacta usa el color de la página al 90 %, conserva el mismo conjunto de botones y
muestra el título pequeño centrado. En temas mate la página conserva el fondo del tema.

## Reproductor

| Layout | Descripción |
|---|---|
| `MOCHY` ("Ondara", por defecto en el tema Ondara) | Portada a sangre, insignia del códec, transporte de tres botones y tarjeta de letra. Mantener la portada abre los ajustes del reproductor. |
| `CINEMATIC` ("Cine") | Canvas corto en bucle a pantalla completa (Apple Music, Tidal o un clip de YouTube). El bloque inferior tiene tres líneas transparentes reservadas para la letra sincronizada, con sombra negra al 45 % y radio de 16 dp. Le siguen la fila de canción con ✕ y ⊕, progreso, transporte y acciones. El audio se reproduce con el canvas silenciado como fondo. Sin canvas se muestra la portada. |
| `BENTO` (Tinta) | bloques: portada, título/artista (claro), progreso (primario), controles (apagado) |
| `ARTWORK_HERO`, `IMMERSIVE`, `MINIMAL`, `VINYL` | los de la v1 |

Los siete layouts llenan exactamente el primer viewport con los controles. Un chevron discreto encima de
las acciones indica que hay más contenido. Al desplazar se ve la tarjeta "Vista previa de la letra", con
hasta cinco líneas sincronizadas en blanco al 100 % (activa) y al 55 % (resto) sobre el dominante de
la portada oscurecido a AA. Debajo están "Créditos" y "Acerca del artista". Los títulos que desbordan
se desplazan tras una pausa de 2 s, con una máscara de 20 dp en ambos bordes. Con movimiento reducido
se truncan con elipsis.

La letra completa ocupa toda la pantalla con la portada desenfocada y un velo tonal que llega bajo las
barras de sistema. El encabezado queda dentro del inset de estado e incluye el chevron de cierre,
la carátula, título y artista en una línea cada uno, favorito y menú.

El usuario elige el layout en Ajustes › Reproductor (chips que aplican al instante y vista previa con el
reproductor real); "Según el tema" usa el del `ThemeSpec`. Cambiar el layout en el editor de temas lo aplica
("Según el tema").

### Tutorial de gestos (v8)
Pantalla completa con encabezado «Tutorial», subtítulo «Aprende los gestos del reproductor» y «n/3 · tarea».
El reproductor real va dentro de un marco de teléfono (bisel de 8 dp, #3B3B3B). Una nota (#2C2C2C, tinta #ADADAD)
explica cada gesto durante 2 s y luego se retira. «Siguiente paso» se activa al completar las tareas de la página;
«Omitir» sale en cualquier momento.

## Perfil

El bento muestra la foto grande, el nombre, el ánimo, la canción del día, las estadísticas y
"Escuchando desde". El avatar pequeño aparece en el encabezado de las pestañas y en Cuenta. Cuando
falta una foto se usan iniciales, y cuando falta un nombre el bloque ofrece "Agregar nombre".
La foto se elige con Photo Picker y se recorta a un cuadrado con zoom y arrastre. El efecto píxel
opcional usa un mosaico de 32, 48 o 64 bloques con Bayer 4×4 a dos tonos del tema. El perfil se puede
compartir como imagen.

## Curvas de animación

| Animación | Especificación |
|---|---|
| Presión de cualquier elemento táctil | escala a `motion.pressScale`; vuelta con spring `damping 0.55, stiffness 700` |
| Spring del tema (`motion.spring()`) | `dampingRatio` / `stiffness` del JSON (Ondara 0.80/380 · Mono 1.0/900 · Vinilo 0.74/200 · Neón 0.60/520) |
| Mini → reproductor completo | `SharedTransitionLayout` + `SeekableTransitionState`; el arrastre hace `seekTo(fracción)`; al soltar, spring `damping ≥ 0.8, stiffness × 0.7`; umbral 22 % |
| Portada que respira | escala 1.0 ↔ 0.82, spring `damping 0.7, stiffness 260` |
| Play/pausa | interpolación de vértices barras ↔ triángulo, spring `damping 0.75, stiffness 500` |
| Mesh gradient | 4 focos en órbita, ciclo de 20 s (`t · 2π/20`); cambio de paleta `tween 800 ms` |
| Transición de tema | *circular reveal* desde el toque, spring `damping 1.0, stiffness 110` (~400 ms) |
| Letra: línea activa | scroll con `motion.spring()`; énfasis (escala 0.94→1, alfa 0.34→1) con spring; barrido de palabra con borde difuminado de 28 dp |
| Listas | entrada escalonada `staggerMs` (30 ms) por elemento, máx. 12, solo la primera vez |
| Large title collapse (todas las pestañas) | el título escala 1→0.8 y se desvanece en 72 dp de scroll; el velo de vidrio aparece en los primeros 20 dp y el título pequeño en el último 40 % |
| Barra inferior | encogido/expansión con spring `dampingRatio 0.8`; el ancho se interpola en la fase de layout; el resaltado de pestaña se desliza con el mismo spring |
| Héroe inmersivo | parallax 0.5×; *stretch*: el sobre-desplazamiento (resistencia 0.5) escala la imagen anclada arriba y vuelve con el spring del tema; la barra de vidrio entra con fundido + 10 dp |
| Hoja de Cuenta | escala 0.72→1 desde la esquina del avatar + alfa, spring del tema |
| Tramado → color | mezcla del shader 1→0 en `tween(300)` |
| Perfil | bloques en entrada escalonada de 40 ms; inclinación 3D al mantener presionado |
| Cine | crossfade del bucle del canvas 350 ms; canvas/portada 400 ms; controles visibles en todo momento; Ken Burns 24 s; ondas de doble toque; cambio de línea de letra con fade + desplazamiento dentro del espacio fijo |
| Vinilo | 200°/s; al pausar frena con `motion.gentle()` |
| Hápticos | `tick` en play/pausa, saltos, chips e interruptores; `edge` al tope de un deslizamiento; `confirm` en pulsación larga y al coger un elemento de la cola |

**Reducir animaciones** (escala de animación del sistema = 0): los springs pasan a `tween(150)`, el
reveal de tema a un fundido de 150 ms, el mesh y el vinilo quedan estáticos, y desaparecen el
shimmer, el stagger y el blur de las líneas de letra. El layout Cine usa la portada estática en lugar del vídeo.

## Rendimiento

- Lo que cambia cada frame (progreso del mini-reproductor, uniforms del shader, barrido de la letra,
  pulso de Neón) se lee en la fase de dibujo: cero recomposiciones.
- `LazyColumn` siempre con `key` y `contentType`.
- Miniaturas pedidas al tamaño justo (`String.thumbnail(px)`).
- Presupuesto: 60 fps mínimo en gama media; se mide con `:benchmark` (`ScrollBenchmark`, `StartupBenchmark`).

## Insignia de calidad (v6, REF 9‑C)

- **Diseño propio**: píldora con borde de 1 dp al 85 % del color del texto, esquinas al 50 %, texto `type.mono`
  ("Hi-Res 24/96", "Lossless 16/44,1", "Hi-Res DSD64"). No usa el logotipo "Hi-Res AUDIO" de la Japan Audio
  Society (marca registrada con licencia) ni su dorado/negro: hereda el color de los tiempos de cada layout.
- **Ubicación**: debajo de la barra de progreso, centrada entre el tiempo transcurrido y el total (componente
  `Progress`, compartido por los layouts completo, portada, inmersivo, vinilo, mínimo, Cine y el bento de Tinta).
  "Cargando…" y los errores tienen prioridad sobre la insignia en ese hueco.
- **Reglas** (`badgeFor`, O(1)): Hi-Res = códec sin pérdida con ≥ 24 bits o > 48 kHz (DSD siempre); Lossless =
  sin pérdida de calidad CD; los códecs con pérdida (MP3, AAC, Opus, Vorbis — todo YouTube Music) nunca la llevan.
  La insignia describe la **fuente**; no promete salida bit a bit.
- **Interacción**: tocarla abre "Información de audio" (`OndaraSheet`): fuente, proveedor, códec, bits, frecuencia,
  bitrate, canales, salida, DAC USB, bit-perfect y re-muestreo, con una nota de que la insignia no garantiza la ruta.
- Mide ~22 dp para no mover los tiempos; la prueba de toque se amplía a 48 dp (`minimumTouchTargetSize`).

## Laboratorio de audio (v8)

Se abre desde el hub «Ondara» y el reproductor. Portada: tarjetas con una escena arriba (visualizador, velocidad)
y filas debajo: Ecualizador, Velocidad y efectos; Salida, AudioPass, AutoEQ; Escenario 3D, Mezclador, Audio
espacial del dispositivo; Transiciones, Orden de fuentes, Calidad de streaming. La página de efectos apila arriba
los efectos activos (abanico) y ofrece Velocidad y tono, Sala, Audio 8D, Sonoridad y Volumen exponencial, cada uno
con su dibujo animado. En `PerformanceTier.MINIMAL` el visualizador es estático. La equivalencia opción por opción
está en `AGENT.md` («Laboratorio de audio v8: equivalencias»).

## Motor de audio y Ruta de la señal (v7)

- **Motor de audio** (Ajustes → Motor de audio, pantalla completa): arriba el panel **Ruta de la señal**; debajo,
  «Salida» con píldoras por salida (la activa primero, «· conectado, activo») y su configuración en filas de
  elección, deslizadores con valor («Ganancia · 0,0 dB») e interruptores. Las opciones no disponibles se muestran
  con su motivo («Requiere un DAC con unidad de volumen…», «DSD nativo aún no disponible; se usa DoP»), nunca se
  esconden en silencio. Los ajustes que aún no actúan llevan una nota bajo el control.
- **Ruta de la señal** (panel con borde, `surface` elevada): titular de estado («Bit-perfect verificado»,
  «Bit-perfect (sin verificar todavía)», «No bit-perfect: <motivo>»), minutos verificados y MD5 del decodificador
  en texto secundario, etapas en orden (fuente → procesos → salida) y la etapa que altera las muestras en el color
  de acento con «Se pierde aquí · <motivo>». Con el DAC reclamado, «Diagnóstico del motor USB»: llenado del búfer,
  deriva en ppm, carga del hilo, vaciados y errores de URB.
- También se abre sola desde la fila «Ruta de la señal» de «Información de audio» en el reproductor.
