# Tema Spotify: la función sí, el aspecto no

Este documento fija cómo se trabaja sobre el tema **Spotify** de Ondara. Va dirigido a cualquier
persona o agente que añada funcionalidades o fusione ramas en este repositorio.

La idea se resume en una frase:

> **En Spotify se añade lo que hace, no se cambia cómo se ve.**

El tema Spotify es un tema con *chrome* propio (inicio, biblioteca, detalles, filas y
mini-reproductor inspirados en Spotify) y su diseño está **congelado**: no se rediseña, no se
"moderniza" y no se le aplican los rediseños que se hagan en los demás temas.

## Regla 1 · Paridad funcional (obligatoria)

Toda función, arreglo o pantalla nueva debe funcionar con el tema Spotify activo.

- Lo que se añade en `core/domain`, `core/data` o `source/*` funciona en todos los temas; no hay
  excepciones por tema.
- Si se añade una sección, un menú, una acción o un evento nuevos, **también se conectan en la ruta
  de Spotify** (`HomeSpotify.kt`, `LibrarySpotify.kt`, `SpotifyDetail.kt`, `SpotifyRows.kt`).
- Nunca se responde "eso es solo para los otros temas" ni se deja Spotify a medias.

## Regla 2 · Aspecto congelado (prohibido)

No se cambia el aspecto del tema Spotify. Esto incluye, sin excepción:

- Paleta (`spotify.json`): negro `#121212`, verde `#1ED760` (v9, medido en la app de 2026), grises y rojo de error.
- Tipografía (Inter, pesos, escala, tracking) y etiquetas en mayúsculas.
- Formas: radios 4 / 6 / 10, portadas a 4, controles tipo píldora.
- Materiales (sin desenfoque, opacidad y saturación a 1, sin borde fino ni ruido) y movimiento.
- Navegación inferior, fondo sólido, listas planas y reproductor inmersivo.
- Cabeceras, pestañas, chips, filas, portadas, mini-reproductor y botones del tema.
- Los rediseños de otros temas **no se portan** a Spotify.

## Qué hacer en cada caso

| Cambio que llega | Qué se hace en Spotify |
|---|---|
| Función nueva (descargas, menú, sección, evento, ajuste) | Se implementa y se conecta con los componentes que ya tiene el tema. |
| Arreglo de lógica, datos, reproducción o red | Se aplica igual que en el resto. |
| Pantalla nueva | Se crea su versión con el chrome de Spotify, sin copiar el estilo de otro tema. |
| Rediseño visual ("cambia este botón", "nuevo estilo de fila") | **No se aplica.** Se queda en los otros temas. |
| Cambio de tokens compartidos que afecte a Spotify | Se revisa que Spotify no cambie; si cambia, se ajusta para conservar su aspecto. |
| Función que no encaja en el diseño actual | Se oculta en Spotify y se anota en el PR; no se rediseña para meterla. |

## Archivos que forman el tema

| Archivo | Papel |
|---|---|
| `core/designsystem/src/main/assets/themes/spotify.json` | Tokens del tema (colores, tipos, formas, materiales, movimiento, layout). |
| `core/designsystem/.../component/SpotifyChrome.kt` | Chips, títulos de sección, botón de reproducir, botón de icono, burbujas de descarga y de me gusta, y portada de Ondara Flow. |
| `core/ui/.../SpotifyRows.kt` | Filas de canción (con los tres puntos del menú), medio, playlist y artista. |
| `feature/player/.../FullPlayer.kt` | Corazón del reproductor: en Spotify es la bolita «+» de Tus me gusta; mantenerla pulsada abre el selector de playlist. |
| `core/ui/.../SpotifyDetail.kt` | Cabecera y detalle de listas, álbumes y artistas. |
| `core/ui/.../SpotifyDownloads.kt` | Progreso de descargas. |
| `feature/home/.../HomeSpotify.kt` | Inicio del tema (estanterías, tarjeta Ondara Flow). |
| `feature/library/.../LibrarySpotify.kt` | Biblioteca del tema (Recientes, Playlists, descargas, hoja de opciones). |

Cualquier PR que toque estos archivos pide revisión automática al dueño del tema (ver
`.github/CODEOWNERS`).

## Cómo añadir una función nueva

1. Implementa la lógica en `core/domain` / `core/data` / `source/*`, igual que para el resto.
2. Conéctala en la ruta de Spotify usando los componentes existentes de `SpotifyChrome.kt`,
   `SpotifyRows.kt` y `SpotifyDetail.kt`.
3. Si necesitas un componente que no existe, constrúyelo con los tokens de `OndaraTheme.*` y el
   estilo del tema (radios pequeños, verde de acento, sin desenfoque).
4. Comprueba que sigue funcionando con el resto de temas.

## Cómo integrar cambios del dueño u otra línea de trabajo

Al fusionar `feat/v8-mochy` u otra rama en `main`:

1. Acepta sin discusión todo lo de `core/domain`, `core/data`, `source/*` y los tests.
2. En `Home.kt` y `Library.kt` conserva la rama `if (OndaraTheme.spotifyChrome)` **tal como está**;
   solo añade dentro los enganches de la función nueva.
3. Si el conflicto es visual en un archivo del tema, gana la versión de Spotify; el rediseño se
   queda en los otros temas.
4. Si el conflicto es de lógica, gana la lógica nueva y se adapta la presentación de Spotify.

## Comprobación antes de dar un PR por bueno

- [ ] La app arranca con el tema Spotify y se recorren Inicio, Buscar, Biblioteca, Radio,
      Reproductor y el detalle de una lista.
- [ ] La función nueva se ve y funciona en Spotify.
- [ ] El aspecto del tema no ha cambiado (colores, formas, cabeceras, filas y mini-reproductor).
- [ ] `./gradlew detekt` y los tests en verde (incluye `SpotifyThemeFrozenTest`).
- [ ] Si se tocó un archivo del tema, el PR lo explica.

## Candados técnicos

- **`SpotifyThemeFrozenTest`** (`core/designsystem/src/test`) compara el tema con sus valores
  exactos. Si alguien cambia un color, una forma o el layout, el CI falla.
- **`.github/CODEOWNERS`** pide revisión del dueño cuando un PR toca archivos del tema.
- **Plantilla de PR** con las casillas de paridad y de diseño.

## Si el cambio de aspecto es intencionado

Solo el dueño del tema puede cambiar su diseño. En ese caso, en el mismo PR:

1. Se explica el motivo en la descripción.
2. Se actualizan los valores esperados de `SpotifyThemeFrozenTest`.
3. Se adjunta una captura del antes y el después.
