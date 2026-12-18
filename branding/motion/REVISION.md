# Revisión de movimiento · Espira

Lectura estática de la implementación local. Las líneas corresponden a esta versión del árbol. Los costes son hipótesis que se deben medir en dispositivo. Los casos de comprobación indican cómo aceptar cada cambio.

Las rutas `theme/`, `component/` e `icon/` parten de `core/designsystem/src/main/kotlin/app/ondara/core/designsystem/`. Las de `player/` parten de `feature/player/src/main/kotlin/app/ondara/feature/`.

## P0 · Estado y accesibilidad

### 1. Una confirmación interrumpida puede quedarse dibujada

`component/Signature.kt:308–329,350–352`. Al desmarcar durante los 560 ms, la nueva clave de LaunchedEffect cancela la animación anterior. La rama de salida restablece el glifo pero deja el valor parcial de burst. El dibujo sigue aceptando cualquier valor menor que 1. Cambiar a movimiento reducido durante la animación tampoco reinicia el efecto porque la única clave es liked.

**Cambio.** Al desmarcar, llevar burst a 1 antes de animar la salida. Al reducir, cancelar y normalizar ambos valores. Incluir los cambios de presupuesto en las claves y condicionar el dibujo a que la marca siga activa y permitida. Conservar la protección contra animación en el montaje inicial.

**Prueba.** Marcar y quitar tras 80 ms, repetir con Tinta y activar reducción a media expansión. Deben desaparecer los restos y la escala debe terminar en 1.

### 2. Neón mezcla dos señales y el filtro no garantiza el límite de destellos

`player/FullPlayer.kt:287–300,314–328` usa la fuente directa para el fondo y la escala de portada. `component/Effects.kt:94–120` filtra el botón, pero cuando el nivel supera 0,005 aparecen de golpe dos capas con alfa base de 0,10 y 0,18. Una señal que oscile cerca de ese umbral puede alternarlas. En `theme/MotionSignature.kt:36–40,165–174` y `component/Signature.kt:248–250` se interpreta la frecuencia de corte de unos 0,72 Hz como máximo absoluto. El filtro atenúa las frecuencias superiores y todavía deja pasar parte de ellas.

**Cambio.** Compartir un nivel suavizado por reproductor, apagarlo sin reproducción efectiva y hacer que ambas opacidades partan de cero de forma continua. Limitar cambios de luminancia en el resultado compuesto. Corregir los comentarios que dan la accesibilidad por probada.

**Prueba.** Capturar silencio cercano al umbral, pulsos a 4 y 8 Hz, pausa y cambio de portada clara a oscura. Analizar luminancia, rojo y superficie afectada en ventanas móviles de un segundo. Exigir ≤ 3 destellos/s. Esta revisión no demuestra que se exceda el límite.

## P1 · Coherencia perceptible y energía

| Evidencia | Consecuencia y cambio propuesto | Comprobación |
|---|---|---|
| `player/PlayerHost.kt:183–193`, `player/FullPlayer.kt:146`, `player/CupertinoPlayerBackdrop.kt:38–46,65–72` | active equivale a reproductor expandido. La deriva de 26 s continúa con la música en pausa en FULL compatible. Usar un reloj acumulativo condicionado por visibilidad y reproducción efectiva. Conservar la última fase al pausar. | Mantener la vista abierta 30 s en pausa. Cero solicitudes de cuadros de deriva y reanudación sin salto. |
| `player/PlayerControls.kt:82`, `component/Effects.kt:93–99`, `component/Signature.kt:257–269` | El botón recibe isPlayingOrBuffering. Durante una espera de red Neón puede seguir muestreando en cada cuadro aunque el nivel sea cero. Separar el estado que muestra el glifo del permiso para procesar amplitud. | Forzar una espera de 10 s. Mantener la opción de pausar sin reloj reactivo. |
| `player/OndaraPlayerLayout.kt:91`, `player/FullPlayer.kt:430–435`, `component/Controls.kt:262–268,324–347` | MOCHY pide la onda y a la vez selecciona coverTrack, que la excluye. La firma falta en la vista principal. Probar la onda en reposo gestual sobre la pista de 7 dp, conservando extremos, ausencia de pulgar y expansión a 14 dp. Medir legibilidad sobre portada antes de adoptarla. | Comparar 0 %, 1 %, 50 % y 100 %, con letra y búsqueda. El extremo debe coincidir con la posición recta. |
| `theme/MotionSignature.kt:55–65`, `component/Controls.kt:262–268,330–341` | El comentario promete movimiento continuo de la onda en LIGHT. El reloj queda detenido y el nivel sube, de modo que se ve un seno fijo. En FULL el reloj sigue avanzando durante una pulsación larga aunque la onda ya sea plana. Mantener fase fija en LIGHT y documentarla. Suspender el reloj FULL cuando la onda queda oculta. | Comparar la fase a 0 y 900 ms en LIGHT y observar el reloj tras 2 s de arrastre en FULL. |
| `icon/OndaraBrand.kt:47–48,76–84` y `app/src/main/res/drawable-v31/splash_mark_animated.xml:16–29` | El resorte 0,8 / 420 en Compose no usa SETTLE_MS. Puede cambiar la entrega al encabezado. Para hacer coincidir ambas marcas, usar 180 ms con la misma desaceleración cúbica y normalizar la escala si se reduce a mitad del gesto. | Comparar capturas a 420, 640 y 820 ms. Verificar que onDrawn se emite una sola vez. |

## P1 · Trabajo por fotograma

1. **Paleta en composición.** `theme/OndaraTheme.kt:126–128,141–146,178–195` lee doce colores animados para construir y publicar OndaraColors. En Dinámico cada portada puede provocar 800 ms de invalidaciones de consumidores. En menor escala, `component/Controls.kt:169–170,196–205` consume colores animados al construir modificadores. Medir recomposiciones al saltar de canción. Publicar la paleta objetivo una vez y animar localmente superficies grandes en dibujo. Mantener contraste de los textos durante todo el fundido.
2. **Gradientes reconstruidos.** `component/Effects.kt:239–255` crea cuatro listas y cuatro pinceles radiales por dibujo en API anteriores a 33. `player/FullPlayer.kt:293–299` repite el patrón para el halo. Cachear los degradados por tamaño y color, con centros locales, y moverlos mediante transformaciones de dibujo. Modular el alfa al dibujar. Leer tiempo y nivel dentro de onDraw, fuera de la construcción de la caché. Comparar asignaciones durante 30 s en API 31 y 33.
3. **Objetos transitorios.** `theme/MotionSignature.kt:121–139` crea un EntryFrame por evaluación activa y en LIGHT además una copia, consumidos en `component/Controls.kt:605–613`. `component/Effects.kt:137–153` construye dos Path por dibujo del glifo. Generar directamente el resultado ligero y reutilizar los trazados por instancia con reset. Medir primero en entradas simultáneas y alternancias rápidas. Son costes acotados a redibujos, de menor prioridad que el fondo continuo.

Conservar las lecturas diferidas de `component/Signature.kt:161–180`, `component/Effects.kt:225–236` y `player/OndaraPlayerBackdrop.kt:58–79`. El delegado de tiempo se consume dentro del dibujo. El reloj ambiental y el suavizador sí salen al desactivarse. El marcador de carga puede seguir mientras falten datos, independientemente de la pausa musical.

## P2 · Identidad y mantenimiento

- **Evitar trabajo invisible.** `component/Signature.kt:135–158,200–228` anima wave aunque Cupertino y Mono solo pinten hold. Vinilo, Neón y Dinámico solo usan wave. Activar únicamente los canales consumidos. Comprobar toque corto, pulsación larga y cancelación al desplazar.
- **Reservar la onda para Ondara.** `component/Signature.kt:317–347` repite seis gotas en Cupertino, Vinilo y Dinámico. Neón añade otro halo incluso en LIGHT. Probar un solo cambio de peso en Cupertino, un surco fino en Vinilo y un relleno de portada en Dinámico. En LIGHT conservar el glifo y una sola capa como máximo. Comparar a tamaño real con el dedo sobre el botón.
- **Unificar configuración.** `theme/ThemeSpec.kt:182–190` expone signature, pero `theme/MotionSignature.kt:60–80` no lo consulta. El único caso que usaría themeStaggerMs es STANDARD y sale antes por presupuesto. Definir si se admite personalización, conectar intensidad cero al apagado y distinguir paso automático de valor explícito. Actualizar `DESIGN.md:38,212–213` con el carácter y los resortes efectivos de `theme/Tokens.kt:226–237` y ondara.json.
- **Revisar el conteo.** `theme/MotionSignature.kt:33–34,80` describe ocho elementos pero admite nueve instantes de inicio, del 0 al 8. Si se mantiene el ritmo actual, documentar ocho intervalos y probar índices −1, 0, 7, 8 y 9.
- **Alinear la reducción.** `component/Effects.kt:208–224` solo aplica snap a la paleta de malla cuando el fondo es claro y hay reducción. Con fondo oscuro queda un tween de 800 ms aunque el reloj esté quieto. Separar preferencia de accesibilidad y nivel ligero, luego aplicar la misma regla de reducción en ambos esquemas. Verificar con cambios de portada en claro y oscuro.
