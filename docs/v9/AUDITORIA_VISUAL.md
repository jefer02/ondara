# Ondara v9 · Auditoría visual

Las referencias medidas están en [Apple Music](REFERENCIAS_APPLE_MUSIC.md) y [Spotify](REFERENCIAS_SPOTIFY.md).
El estado indica qué se cambió en el código y qué queda pendiente. No hay capturas comparativas de antes y después, porque no había dispositivo.
Las de Roborazzi se generan con `:feature:home:testDebugUnitTest` en `feature/home/build/outputs/roborazzi/`.

## Cupertino (diferencias 1–15 de la referencia)

| # | Cambio | Estado |
|---|---|---|
| — | Eliminar el bloque «¡Gacha por aquí!»: `homeRandomHero=false`, sin hueco, sin trabajo asociado | Hecho |
| 1–2 | Píldora flotante de vidrio con Buscar aparte y encogimiento al desplazar (`FLOATING_GLASS_PILL`) | Hecho |
| 3 | Medidas exactas de la píldora (56 dp, margen de 20 dp) | Pendiente: constantes globales |
| 4 | Mini-reproductor en cápsula con artista, a `spacing.sm` sobre la barra | Hecho |
| 5 | Material 0,72, saturación 1,5, blur 30 | Hecho |
| 6 | Efecto de borde de desplazamiento en las pestañas raíz | Pendiente |
| 7 | Radio de 6 dp en las portadas de estante | Hecho |
| 8 | «Selecciones para ti» de 228 dp | Hecho |
| 9 | Leyendas de 13 sp regular | Hecho |
| 10 | 32 dp entre secciones | Hecho |
| 11 | Márgenes de 28 dp en el reproductor | Hecho |
| 12 | Glifos de 40 y 34 dp | Hecho |
| 13 | Variantes de Álbum, Playlist, Artista, Biblioteca y Búsqueda | Pendiente |
| 14 | Letras de 28/34 en negrita y onda suave | Hecho |
| 15 | Spring 200 / 0,9 | Hecho; hay que probarlo en un dispositivo |

## Spotify (diferencias 1–15)

| # | Cambio | Estado |
|---|---|---|
| 1–2 | Mini-reproductor tintado con la portada, con transición, y progreso blanco con pista | Hecho |
| 3 | Play blanco de 64 dp | Hecho |
| 4 | Fondo del reproductor con degradado en lugar de malla | Pendiente |
| 5 | Inicio sin título; avatar y píldoras en la misma fila | Hecho |
| 6 | Accesos de 48 dp | Hecho |
| 7 | Margen de 16 dp (`SpotifyGutter`) | Hecho en Inicio y Detalle; Biblioteca pendiente |
| 8 | Píldoras de 32 dp, #333333 y 13 sp | Hecho |
| 9 | Verde #1ED760 | Hecho |
| 10 | Portada centrada al 66 % que se encoge al desplazar | Hecho |
| 11 | Play de detalle de 48 dp | Pendiente |
| 12 | Barra inferior con degradado y pestaña «Crear» | Pendiente |
| 13 | Biblioteca con orden y cuadrícula | Pendiente |
| 14 | Degradado vivo de 3 paradas hasta 470 dp | Hecho |
| 15 | Tarjetas de 150 dp | Hecho; «Mostrar todo» pendiente |

## Accesibilidad

- Las píldoras nuevas exponen el estado `selected`.
- El encabezado de Inicio en Spotify expone `heading` y la descripción «Inicio».
- Las animaciones nuevas leen sus valores en la fase de dibujo: el color del mini, el desvanecimiento de la portada y la píldora.
- Esas animaciones usan los tokens de movimiento, que con movimiento reducido pasan a `snap` o `tween`.
