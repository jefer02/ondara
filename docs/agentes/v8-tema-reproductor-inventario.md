# Reproductor Ondara · REF 10, paneles 14–15

Referencia GPL-3.0: Mochy Music, árbol app/src/main/kotlin/com/mochyy/mochymusic. Los paneles muestran el estilo Flagship con portada EDGE_TO_EDGE, transporte THREE y barra STACK. La carátula ocupa toda la anchura; los metadatos quedan sobre su borde inferior y la tarjeta bajo el transporte.

| Origen | Componente y medidas de referencia |
|---|---|
| ui/player/BottomSheetPlayer.kt, constants/Dimensions.kt | Columna de hasta 600 dp, margen de controles 32 dp, elevación visual de controles 64 dp y de la barra 6 dp; separación de metadatos 16 dp. |
| ui/player/styles/ModulePlayerStyle.kt y ModulePlayerPages.kt | Variante configurable por módulos; reserva superior 64 dp y botón 36 dp. Los paneles muestran la composición Flagship. |
| ui/player/SongInfoRow.kt | Botones de 34 dp separados 7 dp, glifo 18 dp, contenedor blanco 15 % (activo 30 %). Marquee de una pasada tras 3000 ms a 30 dp/s. Chevron con resorte 0,55/380 y cambio de color de 280 ms FastOutSlowIn. |
| ui/component/AudioFormatBadge.kt y ui/player/StreamFormatBadge.kt | Para texto de códec se usa la segunda referencia: altura 20 dp, radio 31 %, borde 6,25 %, margen horizontal 29 %, letra 50 % de la altura, blanco 55 %. |
| ui/player/PlayerControls.kt | Ancho útil × 0,21 acotado a 64–96 dp, glifo × 0,73, separación × 0,09 acotada a 22–40 dp. Escala pulsada 0,86, resorte 0,54/720. |
| ui/player/PlayerProgressSlider.kt | Pista en caja de 28 dp, tiempos con 4 dp extra de margen, entrada/salida 220/160 ms, estiramiento máximo 26 dp. |
| ui/player/MiniLyricsTicker.kt | Línea activa 17/22 sp, futura 13/17 sp al 38 %, letra sin cantar al 45 %, resorte de línea 0,86/StiffnessLow. |
| ui/player/PlayerBottomCardStack.kt y PlayerPageTransition.kt | Tarjeta de 46 dp, radio 24 dp, margen 26 dp, texto a 18 dp. Borde 1,15 dp al 8 %, relleno blanco al 2,5 %. Apertura 0,82/230, cierre 1/280. |
| ui/player/PlayerHandle.kt, SongCarousel.kt | Tirador 100 × 5 dp, centro 10 dp bajo la barra de estado, color en 300 ms. Cambio de pista a media anchura; cambio de página 40 dp en BottomSheetPlayer. |
| ui/theme/PlayerColorExtractor.kt y CoverThemeColor.kt | Muestra de 112 px, desde 62 % de altura hasta el borde inferior, máximo 12 colores. Saturación HSL × 0,9 (tope 0,62); luminosidad × 0,5 (0,09–0,3). Ondara dispone de rememberArtworkPalette y ColorMath para la legibilidad. |

## Gestos del tutorial

- Mantener la portada abre Ajustes de reproductor. Arrastrarla a la izquierda media anchura avanza si hay otra pista; a la derecha retrocede. También se acepta un lanzamiento que supere 500 dp/s en ese sentido.
- Tocar el tirador superior minimiza. Arrastrarlo hacia abajo usa el gesto de cierre de Ondara.
- Tocar el corazón alterna favoritos. Tocar el chevron abre las opciones de la canción.
- Tocar o arrastrar la barra busca una posición. Tocar la insignia del códec abre Ruta de la señal.
- Tocar la tarjeta inferior o arrastrarla 40 dp hacia arriba abre la letra. El tirador de la letra acepta toque o arrastre de 40 dp hacia abajo. Atrás también cierra.
- Desplazar el contenido revela acciones, créditos y artista. Tocar Cola abre la cola; mantenerla abre el ecualizador. Los botones centrales retroceden, alternan reproducción y avanzan.
