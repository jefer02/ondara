# Referencias Apple Music para el tema Cupertino (v9)

**Generación de referencia: iOS 26 (26.0–26.4, Liquid Glass).** Es la generación que mejor está documentada
(HIG actualizada, WWDC25) y la misma que usan `ref2` y `ref4`. Al final se anotan los cambios de iOS 27 / 27.2,
pero no se adoptan.

Solo es investigación: no se toca código. No se usan logotipos ni recursos de Apple. Se describe la disposición,
no se copia el arte.

## Fuentes

| Clave | Qué es | URL |
|---|---|---|
| S1 | Captura iOS 26, Inicio con la barra expandida y encogida (MacStories) | https://cdn.macstories.net/friday-12-sep-2025-10-35-07-1757666130955.png (artículo: https://www.macstories.net/stories/ios-and-ipados-26-the-macstories-review/3) |
| S2 | Captura del Inicio en iOS 18 y en iOS 26 (MacStories) | https://cdn.macstories.net/sat-01-jan-0001-10-25-44-1757665585906.png |
| S3 | Biblioteca con fijados, iOS 26 (9to5Mac) | https://9to5mac.com/wp-content/uploads/sites/6/2025/06/apple-music-pinned-music-library.jpg |
| S4 | Biblioteca oscura con la barra encogida, iOS 26 beta (9to5Mac) | https://9to5mac.com/wp-content/uploads/sites/6/2025/06/apple-music-ios-26.jpg |
| S5 | Reproductor completo, mitad inferior, iOS 26 (9to5Mac) | https://9to5mac.com/wp-content/uploads/sites/6/2025/06/automix-ios-26.jpg |
| S6 | Letras con el menú de traducción, iOS 26 (9to5Mac) | https://9to5mac.com/wp-content/uploads/sites/6/2025/06/ios-26-apple-music-lyrics-translate.jpg |
| S7 | Artista, iOS 27 beta; sirve para medir la barra encogida (9to5Mac) | https://9to5mac.com/wp-content/uploads/sites/6/2026/06/apple-music-ios-27-artist-pages-new.jpg |
| S8 | Biblioteca, iOS 27.2 (9to5Mac) | https://9to5mac.com/wp-content/uploads/sites/6/2026/10/ios-27-2-apple-music-app.jpg |
| HIG-tab | HIG, barras de pestañas | https://developer.apple.com/design/human-interface-guidelines/tab-bars |
| HIG-mat | HIG, materiales | https://developer.apple.com/design/human-interface-guidelines/materials |
| HIG-type | HIG, tipografía (tabla de Dynamic Type) | https://developer.apple.com/design/human-interface-guidelines/typography |
| HIG-lay | HIG, maquetación (layout) | https://developer.apple.com/design/human-interface-guidelines/layout |
| W25 | WWDC25 284, accesorio de la barra de pestañas | https://developer.apple.com/videos/play/wwdc2025/284/ |
| W23 | WWDC23 10158, «Animate with springs» | https://developer.apple.com/videos/play/wwdc2023/10158/ |
| MS3 / MS15 | Análisis de iOS 26 de MacStories (barras / Música) | https://www.macstories.net/stories/ios-and-ipados-26-the-macstories-review/3 · …/15 |
| MR | Guía de Música en iOS 26 de MacRumors | https://www.macrumors.com/guide/ios-26-music/ |
| 9M264 | iOS 26.4: álbumes y playlists a pantalla completa | https://9to5mac.com/2026/02/16/apple-music-in-ios-26-4-has-new-design-for-albums-playlists-and-more/ |
| 9M27 / 9M272 | iOS 27 (página de artista) / iOS 27.2 (pestaña azul) | https://9to5mac.com/2026/06/19/apple-music-in-ios-27-introduces-new-design-changes-in-two-key-areas/ · https://9to5mac.com/2026/10/22/ios-27-2-introduces-design-changes-for-these-apple-apps/ |
| R2 / R4 | Referencias internas | `docs/referencias/ref2_apple_pantallas.png`, `ref4_apple_inicio_esquema.png` |

**Cómo se midió.** Cada captura se pasó a puntos suponiendo un iPhone de 402 pt de ancho (16/17 Pro).
1 pt ≈ 1 dp. Factores: S1 ≈ 2,12 px/pt, S2 ≈ 1,73, S5 ≈ 1,87, S6 ≈ 2,65 y S7/S8 ≈ 1,0. El error es de ±2 dp
porque el borde de la pantalla se estima a ojo.

**Marcas.** **M** = medido sobre la imagen citada. **E** = estimación (inferido, o sin medida directa).
**D** = documentado en texto.

## 1. Datos globales

| Elemento | Valor | Tipo | Fuente |
|---|---|---|---|
| Margen lateral de contenido (Inicio, Biblioteca, Artista) | 16–20 dp. Valor práctico: **20** | M | S1 (19), S2 (17), S8 (16–18), S7 (16–18) |
| Margen lateral del reproductor completo y de las letras | **~29–30 dp** | M | S5 (29), S6 (30) |
| Título grande | 34/41 Bold | D | HIG-type (Large Title, versión enfatizada) |
| Título de sección («Recently Played ›») | ~20–22 sp Bold, chevron a 4–6 dp | M (altura de mayúsculas ≈ 14 pt) / D (Title 2: 22/28) | S1, S2, HIG-type |
| Leyenda de estante: título / subtítulo | **13 sp regular** / 13 sp gris; ~6 dp entre la portada y el texto | M (interlineado ≈ 13 pt) / E (peso) | S1, S2 |
| Celdas de lista | 17/22 Body; subtítulo 13–15 sp gris | D / M | HIG-type, S7 |
| Espacio entre secciones (fin del subtítulo → siguiente título) | **~32 dp** | M | S1 (33), S2 (32) |
| Título de sección → portadas | ~12–14 dp | M | S1 |
| Radio de esquina de las portadas de estante | **~5–6 dp** | M | S1, S2 |
| Radio de las tarjetas grandes (Top Picks, Hecho para ti) | ~12 dp | M | S1, S2 |
| Acento en iOS 26 | rojo/rosa (el de 27.2 lo cambia a azul) | D | 9M272 («the accent color for the active tab is now blue instead of red») |
| Material de la barra y del mini-reproductor | Liquid Glass, variante *regular*. Translúcido: toma el color del contenido que tiene debajo | D / M (S1: la barra se tiñe de rosa o naranja) | HIG-mat, HIG-tab |
| Velo para contenido muy claro bajo vidrio | capa oscura del **35 %** | D | HIG-mat |
| Cabecera al desplazar | **sin barra compacta con título** en Inicio: el contenido pasa bajo la barra de estado con un *scroll edge effect* (fundido y desenfoque suaves). iOS 18 sí tenía la barra «Home» con hairline | M (S2, comparación lado a lado) / D | S2, HIG-lay («use a scroll edge effect» en vez de un fondo sólido) |
| Botones flotantes (⋯, avatar, atrás) | círculos de vidrio de ~44 dp | M | S3 (44), S7 (42–44) |

## 2. Barra de pestañas y mini-reproductor (lo que más pesa)

| Estado | Medida | Tipo | Fuente |
|---|---|---|---|
| Expandida: píldora con 4 pestañas (Inicio · Novedades · Radio · Biblioteca) | ancho ≈ 298 dp, **alto ≈ 55–56 dp**, totalmente redonda | M | S1, S2 |
| Búsqueda | **círculo aparte de 55–56 dp**, a ~8–9 dp de la píldora | M / D («dedicated search tab at the trailing end») | S1, S2, HIG-tab |
| Margen lateral de la barra | ~20 dp; ~20 dp entre la barra y el borde inferior (sin contar el indicador de inicio) | M | S1, S2 |
| Pestaña activa | burbuja resaltada ~77×48 dp detrás del icono y la etiqueta, tintada en acento | M / D («colored glyph plus a highlighted shape») | S1, MS3 |
| Iconos / etiquetas | ~21–22 dp de icono relleno / ~10 sp de etiqueta | M | S1 |
| Mini-reproductor expandido | píldora de **~43–48 dp de alto** y el mismo ancho que barra + búsqueda (~362 dp), **~8–9 dp por encima** de la barra | M | S1, S2, S8 |
| Contenido del mini | portada de ~28–30 dp con radio de ~6; título 15 sp semibold y artista 13 sp en 2 líneas; a la derecha ▶ y ⏭ | M | S1, S2, S8, R2-B |
| Al bajar (minimizada) | la barra se reduce a **un círculo de ~44 dp con la pestaña activa** a la izquierda. El mini **baja y se coloca entre ella y la búsqueda** (~247 dp × 44), y la búsqueda queda en un círculo de 44 dp a la derecha | M / D | S1, S7, HIG-tab, MS3 |
| Mini en línea | quita controles y conserva solo ▶ | M / D («the Music app hides some media controls») | S1, S7, W25 |
| Volver a expandir | al tocar una pestaña, al subir hasta arriba del todo o al desplazar hacia arriba | D | HIG-tab, W25 |
| Gesto oculto | mantener pulsada la barra minimizada y deslizar cambia de pestaña | D | MS3 |

## 3. Pantalla por pantalla

| Pantalla | Datos accionables | Tipo | Fuente |
|---|---|---|---|
| **Inicio** | Título «Home» grande (34) y avatar de 44 dp. Primero **Top Picks**: tarjeta de **~228×303 dp**, radio ~12, portada interior de ~211 dp con ~8 dp de margen y franja inferior de ~76 dp **del color de la portada** con 3 líneas centradas de ~15 sp blancas. Luego estantes de portadas cuadradas de **~148 dp** con ~10–11 dp de separación. «Made for You»: tarjetas de 227×303. «Stations»: cuadradas de 148 | M | S1, S2, R4 |
| **Novedades** | Mismo patrón de estantes que Inicio. No hay captura propia de iOS 26 en esta investigación | E | — |
| **Radio** | Sin captura propia de iOS 26; reutilizar los estantes de Inicio. La radio en directo se mostró como widget | E / D | 9M26 (widget «Live Radio») |
| **Biblioteca** | **Fijados (máximo 6)** en una cuadrícula de 3 columnas de **~113 dp** con ~12 dp de separación, sin título de sección; los artistas en círculo. Debajo, filas de **~52 dp** con icono de acento de ~22 dp, texto de 17 sp a ~60 dp del borde, chevron y separador que empieza en el texto. Luego «Recently Added» en 2 columnas de ~176 dp | M / D | S3, S8, MS15 («I can't set more than six»), R2-C |
| **Búsqueda** | Título grande, avatar y campo redondeado (~36 dp de alto, E). Cuadrícula de **2 columnas** de tarjetas de categoría de color saturado, ~4:3 con radio ~10, y el nombre abajo a la izquierda en blanco y semibold | E (R2 es de baja resolución) | R2-B |
| **Álbum / playlist** | En **iOS 26.4**: «new fullscreen design»; la lista de canciones toma un **fondo de color que complementa la portada**, aunque no sea el mismo color. La cabecera no se pudo medir | D | 9M264 |
| **Artista** | Foto a sangre bajo la barra de estado, que se funde con el color dominante. Nombre centrado de ~30–34 sp bold. Fila de botones de vidrio: ℹ y ☆ de ~46 dp y ▶ **blanco de ~70 dp**. Tarjeta translúcida de «lanzamiento» (radio ~20, portada de ~94 dp). Filas de «Top Songs ›» de ~55 dp con portada de 48 | M (S7 es la beta de iOS 27, que «retains the basic structure of iOS 26») | S7, R2-A, 9M27 |
| **Reproductor completo** | Fondo: la portada desenfocada y animada. Margen de ~29 dp. Título de ~20 sp semibold y artista de 20 regular al 60 % de opacidad, con **☆ y ⋯ en círculos de vidrio de ~30 dp** a la derecha. Progreso: pista de ~6–7 dp con tiempos de ~12 sp y la etiqueta central («Mixing» / calidad). Transporte: ⏮ ⏸ ⏭ con centros a **~98 dp**; glifo de pausa de **~36 dp de alto**, saltos de ~35 dp de ancho. Volumen de ~5 dp de grosor. Fila inferior: letras · AirPlay · cola, a ~105 dp, con iconos de ~21 dp. Verticales: título → progreso ≈ 72, progreso → centro del transporte ≈ 100, → volumen ≈ 95, → fila inferior ≈ 41 | M | S5 |
| **Letras** | Fondo de la portada muy desenfocada; arriba, portada pequeña, título, artista, ☆ y ⋯. Texto **bold alineado a la izquierda, ~28–30 sp**, margen de ~30 dp. La línea activa es opaca, con la **traducción debajo, más pequeña**. El resto va atenuado y **cada vez más desenfocado** con la distancia. Abajo, círculos de vidrio de ~36 dp (traducir/pronunciar a la izquierda, Sing a la derecha) | M / D | S6, R2-D, MR («translated lyrics are displayed alongside») |
| **Cola** | Sin captura medible. Sabemos que se abre desde el icono derecho de la fila inferior y que AutoMix muestra «Mixing» donde va la calidad | M (posición) / D | S5, MS15 |
| **Menús contextuales** | Panel de vidrio **sin desenfocar el fondo**, con los glifos al borde inicial (izquierda). Filas de ~34–44 dp y texto de 17 sp. Panel de ~234 dp de ancho con radio de ~16–20 (S6) | D / M | MS3 («the background around the context menu is no longer blurred»), S6 |

## 4. Movimiento

| Comportamiento | Dato | Tipo | Fuente |
|---|---|---|---|
| La barra se minimiza al bajar y se expande al subir o al tocar | animado; el accesorio «animates down to display inline» | D | W25, HIG-tab |
| Spring por defecto de SwiftUI | `spring(duration: 0.5, bounce: 0)`; *snappy* añade un rebote pequeño | D (firma de la API) / E (el valor de snappy) | W23 |
| Conversión a Compose | stiffness = (2π/0,5)² ≈ **158**, damping = 1 − bounce → 1,0 (snappy ≈ 0,85) | calculado | — |
| Mini → reproductor completo, portada que encoge al pausar, transición a letras y cola | no hay ninguna fuente medible en esta investigación: **se mantiene lo actual** | E | — |

## 5. Las 15 diferencias principales (de más a menos impacto)

| # | Diferencia | Cambio propuesto |
|---|---|---|
| 1 | La barra de Cupertino es la **plana de iOS 18**: ocupa todo el ancho, mide 50 dp, lleva hairline y la búsqueda va dentro. La referencia es una **píldora flotante de vidrio de 4 pestañas con el círculo de búsqueda aparte** | `cupertino.json`: `"navigation": "FLOATING_GLASS_PILL"`. Así entra el `NavPill` (`Layout.kt:359+`), que ya separa la búsqueda y se encoge. Se elimina el uso de `CupertinoTabBarHeight` en `MainActivity.kt:669` |
| 2 | No se encoge al desplazar | Viene con el punto 1 (`collapsed = pill && …` en `MainActivity.kt`). Comprobar el círculo de 44 dp, el mini en línea y la búsqueda en 44 dp |
| 3 | Medidas de la píldora | `Layout.kt`: con Cupertino, `NavPillHeight` 58 → **56 dp** y `NavPillMargin` 12 → **20 dp** en horizontal (deja 12 abajo). Separación píldora–búsqueda: **8 dp** |
| 4 | El mini es un rectángulo de radio 13 dp y 56 dp de alto, y oculta el artista | `MiniPlayer.kt:45`: `CupertinoMiniShape` → `CircleShape` (cápsula). Alto de **48 dp** en Cupertino. Mostrar `artistLine` en 13 sp. Controles ▶ y ⏭ (solo ▶ en línea). Separación con la barra: **8 dp** (`MainActivity.kt:803`, `spacing.xs` → `sm`) |
| 5 | Material casi opaco (`surfaceOpacity 0.97`): no deja ver el contenido | `cupertino.json` → `materials.surfaceOpacity` **0.72**, `saturation` **1.5**, `blur` **30** (E: S1 muestra el tinte del contenido). Añadir un velo del 35 % si lo de debajo es claro (HIG-mat) |
| 6 | Cabecera compacta centrada con blur (`CupertinoCompactHeader`, 48 dp) | `Layout.kt:264-275`: en las pestañas raíz, cambiarla por un *scroll edge effect* (degradado y desenfoque de estado + 24 dp). Dejar solo las acciones como círculos de vidrio de 44 dp. La barra compacta solo en pantallas de detalle |
| 7 | Las portadas de estante usan `shapes.medium` (12 dp) porque Inicio pasa `elevated = true` | `MusicRows.kt:220`: con Cupertino, `elevated` usa `shapes.artwork`. `cupertino.json` → `shapes.artwork` 8 → **6** |
| 8 | Top Picks al 70 % del ancho (~288 dp) | `Home.kt:363`: con Cupertino, `pickWidth` = **228 dp** fijo, tarjeta de 228×303, radio 12 y franja inferior de ~76 dp del color de la portada con 3 líneas centradas de 15 sp |
| 9 | Leyendas de estante de 15 sp (`bodyStrong`) | `MusicRows.kt:240`: con Cupertino, título **13 sp regular** y subtítulo de 13 sp en `onMuted` (estilo `caption` 13/17) |
| 10 | Poco aire entre secciones (`padding(bottom = xl)`, 20 dp) | `Home.kt` en `homeShelf` y Top Picks: con Cupertino, `bottom` = **32 dp**; título → portadas, 12 dp |
| 11 | Márgenes del reproductor de 20 dp | `FullPlayer.kt:332`: con Cupertino, el horizontal pasa de `spacing.screen` a **28 dp**, y se aplica también a los controles y al progreso |
| 12 | Glifos de transporte grandes (play 48, salto 36) | `CupertinoPlayerTokens.kt:56-57`: `playGlyph` **40 dp**, `skipGlyph` **34 dp**, centros a **96 dp**. ☆ y ⋯ en círculos de vidrio de 30 dp junto al título. Fila inferior con letras · AirPlay (salida) · cola |
| 13 | Álbum, playlist, artista, biblioteca y búsqueda **no tienen rama Cupertino** (con grep solo aparecen home y player) | `feature/album`, `feature/playlist`: fondo de la lista tintado con un color complementario de la portada (9M264). `feature/artist`: foto a sangre, ▶ de 70 dp blanco y círculos de 46 dp (R2-A, S7). `Library.kt:370-379`: sin título «Fijados», `take(7)` → **6** y filas de 52 dp con icono de 22 dp |
| 14 | Letras de 26/34 | `Tokens.kt:121`: con Cupertino, `lyric` de **28/34 bold**, alineado a la izquierda, margen de 30 dp, traducción de 17 sp al 70 % y desenfoque creciente en las líneas inactivas (ajustar `lyricsEffects` en el JSON) |
| 15 | Spring del tema: 300 / 0,86 (≈ 0,36 s) | `cupertino.json` → `motion.stiffness` **200**, `dampingRatio` **0.9**: más cerca de `spring(0.5, bounce 0)`, que daría ≈ 158 / 1,0 (W23). Es estimación y conviene probarlo en el dispositivo |

**Sin cambios.** Ya coinciden con la referencia: título grande de 34 bold, sección de 22 bold, body de 17
(`Tokens.kt:105-122`), margen de pantalla de 20 dp (`Tokens.kt:164`), estantes de 148 dp con separación de
12 dp y fondo negro o blanco con superficies `#1C1C1E` / `#F2F2F7`. El acento rosa sigue siendo válido para
iOS 26.

## 6. Cambios de iOS 27 (solo como referencia, no se adoptan)

- La foto del artista se funde con el contenido; info, play y estrella quedan bajo el nombre y lo destacado va en
  una caja aparte. Fuente: 9M27.
- 27.2: la pestaña activa pasa a **azul** y la biblioteca a monocroma. Fuente: 9M272.
- En S8 (27.2) la búsqueda parece ir dentro de la misma píldora de 5 pestañas. No se confirmó, así que se mantiene
  el círculo aparte de iOS 26.
