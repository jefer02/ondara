# Ondara · Guía de marca

La marca de Ondara es **Espira**: una «O» que se enrolla sobre sí misma como la cresta de una ola. Habla del nombre
(*onda*), del movimiento continuo y del cuidado con el que la app trata el sonido. Es una sola banda de grosor
constante construida con arcos de radio conocido; no usa auriculares, notas, barras de ecualizador ni degradados.

El proceso de diseño (cuatro conceptos, tres rondas y las críticas) está en [`notes/`](notes/) y
[`concepts/`](concepts/). La geometría definitiva y su justificación están en [`concepts/RONDA3.md`](concepts/RONDA3.md).
El lenguaje de movimiento que comparte el motivo está en [`motion/MOTION.md`](motion/MOTION.md).

## Archivos

El SVG es la fuente de verdad. Todo se regenera con los scripts (no forman parte del build de la app):

```bash
python3 -m pip install fonttools pillow        # una vez, en un entorno virtual
python3 branding/scripts/build_brand.py        # SVG de marca + vectores de Android
python3 branding/scripts/render_previews.py final      # hoja de contacto y social-preview.png
python3 branding/scripts/render_previews.py concepts   # hojas de crítica de los conceptos
```

| Archivo | Uso |
|---|---|
| `ondara-mark.svg` · `-mono` · `-inverted` | Marca sola: petróleo, negro, plata (sobre fondos oscuros). |
| `ondara-logo-horizontal.svg` · `-mono` · `-inverted` | Marca + palabra en línea (README, cabeceras). |
| `ondara-logo-stacked.svg` · `-mono` · `-inverted` | Marca sobre la palabra (pantallas cuadradas, avatares). |
| `ondara-icon-foreground.svg` · `-background` · `-monochrome` | Capas del ícono adaptativo (lienzo 108 u). |
| `ondara-icon-*-debug.svg` | Variante **Ondara Pruebas**. |
| `social-preview.png` (1280 × 640) | Vista previa del repositorio en GitHub (se sube a mano en *Settings → Social preview*). |
| `preview/icono-hoja-de-contacto.png` | Ícono final en claro, oscuro, monocromo, debug y tres máscaras. |

En la app: `app/src/main/res/drawable/ic_launcher_*.xml`, `mipmap-anydpi/ic_launcher*.xml`,
`drawable/media3_notification_small_icon.xml` (notificación multimedia), `drawable-v31/splash_mark_animated.xml`
(splash de Android 12+), `drawable/splash_window.xml` (splash anterior a Android 12),
`app/src/debug/res/` (Ondara Pruebas), `playback/src/main/res/drawable/ic_stat_ondara.xml` (widget) y
`core/designsystem/.../icon/OndaraBrand.kt` (`OndaraBrand.Mark` y `OndaraBrandMark`, la marca que se traza).

## Construcción

- Lienzo de 108 u. Envolvente de la marca: círculo de **48 u** centrado en (54, 54).
- Banda de **10,5 u**. Vuelta principal de radio 17,5 (eje) centrada en (55,44; 57,33); retorno de radio 10,25
  centrado en (62,4; 55,3). Remates semicirculares de radio 5,25.
- Eje de la cresta inclinado **−16,26°** (vector 24, −7).
- Línea central: `M41.44 67.83 A17.5 17.5 0 1 1 72.24 52.43 A10.25 10.25 0 0 1 52.56 58.17`. Trazada con 10,5 u y
  remates redondos coincide al píxel con el contorno relleno: es la que se anima (subida hasta la cresta al 65,55 %
  del recorrido, giro y asentamiento).

## Color

| Nombre | Hex | Uso |
|---|---|---|
| Petróleo | `#06222A` | Color de marca. Texto del tema Ondara claro. Marca sobre fondos claros. |
| Petróleo profundo | `#041A20` | Fondo del ícono y de la vista previa social. |
| Plata | `#E8E8EC` | Acento del tema Ondara oscuro. Marca sobre fondos oscuros. |
| Niebla | `#F3F8F8` | Fondo del tema Ondara claro. |
| Negro | `#000000` | Fondo del tema Ondara oscuro y del splash. Monocromo. |
| Ámbar | `#FFD48C` | Solo para **Ondara Pruebas** (fondo del ícono de la variante debug). |

Variantes: **color** (petróleo sobre claro), **invertida** (plata sobre oscuro) y **monocromo** (negro o blanco puro;
ícono temático de Android 13+ y notificación).

## Espacio de respeto y tamaño mínimo

- Espacio libre alrededor de la marca: al menos **una banda** (10,5 u a escala, ≈ 22 % del diámetro).
- En el logotipo horizontal la palabra se separa de la marca 1,15 bandas; no se acerca más.
- Tamaño mínimo de la marca: **16 px** en pantalla (24 px en el ícono adaptativo, donde el hueco interior sigue
  abierto) y **8 mm** impresa. Por debajo, usar solo la marca sin palabra.
- Ícono adaptativo: la marca ocupa 48 u del lienzo de 108 u; todo queda dentro del círculo seguro de 66 u, así que
  sobrevive a cualquier máscara (círculo, cuadrado redondeado, gota, *squircle*).

## Usos incorrectos

- No girar, reflejar ni deformar la marca: la inclinación de la cresta es parte del dibujo.
- No cambiar el grosor de la banda ni cerrar el hueco interior.
- No añadir contornos, sombras, brillos, neón, efecto cristal ni degradados.
- No colocar la marca plateada sobre fondos claros ni la petróleo sobre fondos oscuros (usar la variante adecuada).
- No combinarla con auriculares, notas ni ondas sinusoidales: la marca ya es la onda.
- No redibujar la palabra «Ondara» con otra tipografía: usar los SVG (texto convertido a contornos).

## Tipografía

El logotipo usa **Space Grotesk** (peso 600, tracking −0,02 em), la tipografía *display* del tema Ondara, de
Florian Karsten, con licencia **SIL Open Font License 1.1**. El texto está convertido a contornos en los SVG, así que
no hace falta instalar la fuente. La fuente se incluye en la app en `core/designsystem/src/main/res/font/`.

## Licencias

- La marca, los logotipos, las capas del ícono, la vista previa social y los scripts son obra original del proyecto,
  diseñada con Codex (GPT-6.3 Astra) como colaborador y Claude como integrador, y se publican con la licencia del
  repositorio (**GPL-3.0**). No se usaron recursos de terceros, *clipart* ni imágenes generadas a partir de otras marcas.
- Space Grotesk: SIL OFL 1.1 (ver [`CREDITS.md`](../CREDITS.md)).
