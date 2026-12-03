# Inventario previo · REF 10, paneles 11–20

Referencia local GPL-3.0 de realidkroo/Mochy-Music. Rutas relativas al paquete com.mochyy.mochymusic.

| Archivo de origen | Componente y valores observados |
| --- | --- |
| ui/component/AppNavigation.kt | Estadio de 64 dp, radio del 50 %, márgenes 24 dp horizontal y 8 dp vertical. Iconos de inicio y búsqueda de 22 dp, restantes de 24 dp. Opacidad inactiva 0,7, transición de 200 ms. Presión de pestaña 0,85; barra 0,985 e inclinación máxima 4°. |
| ui/component/NavPill.kt y FrostedGlass.kt | Indicador blanco al 10 %, inset 8 dp, gap 4 dp, padding de fila 6 dp. Extremos independientes con amortiguación 0,82 y rigideces 700/320. Elevación 0,55/420 y retorno 0,7/300. Crecimiento 3 dp y brillo ×(1 + 0,7 × elevación). Aparición 200 ms y reconciliación de toque 450 ms. |
| ui/utils/SmoothFrames.kt | Reloj de animación con paso máximo de 25 ms. |
| ui/component/ModuleNavBar.kt y ModuleNavBarMotion.kt | El módulo puede sustituir el indicador, aportar shader y pistas de presión, selección y bucle. Los tiempos vienen del módulo instalado. El chrome base emplea la píldora sin shader de módulo. |
| MainActivity.kt | Reserva la altura de navegación, el mini y el inset del sistema. |
| ui/player/styles/ModuleMiniPlayer.kt | Fila de bloques con espacio 8 dp, margen final 10 dp y opacidad hasta la mitad de la expansión. |
| ui/player/MorphingCover.kt | Mini de 64 dp, portada de 48 dp a 8 dp del borde, texto a 12 dp, controles de 36 dp con gap de 8 dp. Intercambio de icono con escala 0,6, entrada 220 ms FastOutSlowIn y fundido 160 ms, salida 160/120 ms. |
| ui/player/SongCarousel.kt | Resorte críticamente amortiguado, frecuencia angular 18, paso máximo 25 ms, distancia de reposo 0,0005. Texto recorre 0,75 anchos y se desvanece con factor 1,5. |

La integración mantiene los tres modificadores de transición compartida de Ondara. La tinta procede de su paleta clara u oscura y el glifo de la cuarta pestaña es la onda usada en sus créditos.

El título usa 14/20 sp semibold y la segunda línea 12/16 sp semibold, ambos con tracking −0,05 em (ui/theme/Type.kt). El radio inicial de portada es 6 dp (constants/Dimensions.kt). La presión de barra usa spring 1/420; la de pestaña entra con 1/1600, completa el toque corto en 70 ms y vuelve con 0,38/520 (Press3D.kt y TouchFeedback.kt).
