# Ondara en movimiento

Espira sube, gira y se asienta. En la interfaz, el dedo inicia la acción, el cambio de estado se entiende de inmediato y el movimiento se extingue. Solo la reproducción y una carga pendiente justifican actividad sostenida.

[Probar el toque](prototypes/toque.html) · [Explorar la barra](prototypes/progreso.html) · [Recorrer Espira](prototypes/splash.html) · [Revisión técnica](REVISION.md)

## Tres principios

1. **Responder donde ocurrió el gesto.** El frente nace bajo el dedo. Confirmar la acción aunque se interrumpa el efecto. Al buscar, dar prioridad a la posición exacta.
2. **Revelar en orden de lectura.** Hacer legible el contenido antes de que termine de desplazarse. Escalonar grupos visibles una vez y conservar su lugar al volver.
3. **Dar el primer plano a la música.** Reservar el contraste para controles, tiempo y letra. Al pausar, detener los ciclos y dejar que los cambios de estado terminen.

## Ritmo y resortes

Las rutas de diseño parten de `core/designsystem/src/main/kotlin/app/ondara/core/designsystem/`. Tiempos en ms, distancias en dp. Cada par de resorte indica **razón de amortiguamiento / rigidez**. Su duración depende del recorrido y del umbral de reposo.

- `theme/MotionSignature.kt` → `MotionTokensSpec` define instantáneo 90, rápido 160, estándar 280, énfasis 480, respiración 9 000, onda 1 800, índice máximo 8 y constante de suavizado 220. Son referencias. Los componentes también tienen tiempos propios.
- `theme/ThemeSpec.kt` → `motion.character` selecciona la firma. Los valores de `core/designsystem/src/main/assets/themes/*.json` alimentan `OndaraMotion` en `theme/Tokens.kt`. Spotify omite el carácter y hereda STANDARD, fuera de las siete firmas.
- `spring()` usa el par del tema. `bouncy()` usa 0,7 / rigidez del tema y `gentle()` usa 1 / 35 % de esa rigidez. En `component/Basics.kt`, `pressable` comprime con 1 / 1600 y libera con 0,38 / 520 por defecto. El transporte Ondara usa escala 0,86 y 0,54 / 720 en ambos sentidos.
- En `Tokens.kt`, navegación funde en 300 al entrar y 200 al salir. El reproductor se asienta con 0,96 / 80 y la portada compartida espera 65 y viaja 650 con Bézier (0,18, 0,72, 0,2, 1). En modo ligero duran 480 y 440 respectivamente, sin espera. Con reducción son inmediatos.

| Tema | Resorte base | Rápido / medio / lento | Escala pulsada | staggerMs JSON |
|---|---:|---:|---:|---:|
| Ondara | 0,92 / 240 | 150 / 420 / 680 | 0,95 | 30 |
| Cupertino | 0,86 / 300 | 180 / 350 / 550 | 0,97 | 30 |
| Mono | 1 / 900 | 90 / 160 / 260 | 0,98 | 18 |
| Vinilo | 0,74 / 200 | 180 / 380 / 650 | 0,95 | 40 |
| Neón | 0,60 / 520 | 120 / 240 / 420 | 0,93 | 24 |
| Dinámico | 0,78 / 340 | 150 / 300 / 500 | 0,95 | 30 |
| Tinta | 0,95 / 260 | 140 / 280 / 460 | 0,98 | 40 |

## Coreografía de entrada

Asignar índice 0 al ancla de la vista, por ejemplo la portada con el título. Seguir con la primera fila útil y después las secciones secundarias. Mantener el transporte disponible desde el inicio. Es una pauta para elegir índices. `staggeredEntry` en `component/Controls.kt` recibe el índice del llamador y recuerda la aparición con `rememberSaveable`. En Inicio, `HomeMochy.kt:772` limita una serie a los seis primeros.

`MotionPolicy` usa su propio paso para cada firma. El retardo es `clamp(índice, 0, 8) × paso`. En Ondara FULL los inicios caen en 0, 42, 84… 336 ms. Desde el índice 8 todos comparten el mismo retardo y terminan a 816 ms si se montan juntos. En LIGHT el último termina a 488 ms.

| Carácter | Paso FULL / LIGHT | Entrada FULL / LIGHT | Toque FULL / LIGHT | Entrada FULL desde el primer fotograma |
|---|---:|---:|---:|---|
| Ondara | 42 / 21 | 480 / 320 | 560 / 380 | Sube 18 con recorrido cuadrático desde 97,5 %. La opacidad se adelanta. |
| Cupertino | 32 / 16 | 480 / 320 | 260 / 260 | Sube 12 desde 97 % con fundido. |
| Mono | 18 / 9 | 140 / 140 | 120 / 120 | Solo alfa, 60 % a mitad de tiempo. |
| Vinilo | 48 / 24 | 520 / 520 | 620 / 620 | Sube 14 desde 98 % y corrige −1,4° hasta nivelarse. |
| Neón | 26 / 13 | 300 / 300 | 420 / 420 | Sube 6 desde 102 %, con encendido anticipado. |
| Dinámico | 36 / 18 | 480 / 320 | 560 / 380 | Sube 16 desde 96 % con fundido. |
| Tinta | 48 / 24 | 560 / 560 | 720 / 720 | Sube 4 desde 101,5 %. Alfa al cuadrado para que aparezca tarde. |

`EntryChoreography.frame` recibe progreso p con Bézier (0.2, 0, 0, 1), lineal en Mono. Ondara y Neón aplican además a la opacidad `1 − (1 − min(1, k·p))²` con k de 1,4 y 1,2. Todos terminan opacos, a escala natural, sin desplazamiento ni giro.

## Firma de Ondara

- **Apertura.** Seguir la [línea central](../concepts/r3-espira-centerline.svg) sobre 108 × 108, banda petróleo de 10,5 unidades y puntas redondas. De P a Q en 640 ms lineales a escala 0,96. Cruzar la tangencia al 65,5505 % (419,52 ms) sin frenar. Conservar la banda completa y crecer hasta 1 alrededor de (54, 54) en 180 ms con desaceleración cúbica. A 820 ms queda la [marca](../ondara-mark.svg). Así lo especifican [Ronda 3](../concepts/RONDA3.md) y el recurso Android 12+. En Compose, `icon/OndaraBrand.kt` (`OndaraBrandMark`) reproduce lo mismo: 640 ms lineales y asentamiento de 180 ms con desaceleración cúbica (intro de Inicio, onboarding, «Acerca de» y diálogo de actualización).
- **Toque.** En `component/Signature.kt` un frente de 1,5 dp alcanza la esquina más lejana. El retorno de Espira inspira un segundo frente, que arranca cuando el progreso curvado supera 0,18 y alcanza el 72 % del radio. Alfa inicial 26 % y 16 %. El dedo sostenido conserva un velo del 5 %.
- **Espera.** El brillo diagonal de `Skeleton` asciende como la cresta. Cruza en 1 680 ms y descansa 720 ms. Usa el color del texto al 8 %.
- **Confirmación.** Al marcar Me gusta, el glifo parte de 0,72 y vuelve a 1 con 0,42 / 520. Un anillo de 1,5 dp (doble en FULL) libera seis gotas equidistantes durante 560 ms. Si se desmarca a mitad, la firma se borra al instante. Al quitarlo, solo vuelve desde 0,88 con 0,7 / 600. En el transporte MOCHY, reproducir y pausar comprimen el glifo a la mitad en 110 ms con FastOutLinearIn, lo cambian y recuperan con 0,34 / 420.
- **Progreso.** `ProgressWave` lleva la cresta al tramo escuchado. Seno de 30 dp, pico 2,6 dp, período 1 800 ms y atenuación lineal en los 15 dp de cada extremo. `OndaraSlider` muestrea cada 2 dp. La amplitud sube en 700 ms, baja en 420 al pausar o esperar datos y baja en 700 al presionar durante reproducción, con FastOutSlowIn. La fase se congela en pausa y mientras se arrastra. **Disponible en la barra normal y en la pista gruesa de MOCHY** (al pulsarla se ensancha recta a 14 dp). La barra de Cupertino la excluye.
- **Ambiente.** En `feature/player`, `OndaraPlayerBackdrop.kt` funde portadas en 650 ms con FastOutSlowIn. Con desenfoque habilitado, la imagen suavizada respira cada 9 s (escala 1,08 ± 0,035), deriva horizontalmente ±1,8 % en 13 s y verticalmente ±1,2 % en 11 s. La amplitud añade hasta 0,02 de escala y 45 % de brillo bajo el velo. En pausa se conserva la fase y el nivel vuelve a cero.

## Los otros seis caracteres

El toque usa Bézier (0.2, 0.8, 0.2, 1), salvo Tinta (0.1, 0.6, 0.1, 1) y Mono lineal. La presión sostenida sube en 90 ms y sale linealmente en 260. Mono entra de golpe y sale en 120. En Cupertino y Mono la tabla indica la salida visible al soltar. Los barridos de carga son lineales. Las respiraciones alternan alfa del 55 al 100 % con FastOutSlowIn.

Los fondos corresponden al reproductor predeterminado de cada JSON. Cambiar la disposición puede cambiar el fondo. Todos los temas comparten el resorte del glifo; la firma que lo acompaña es propia de cada carácter. Todos comparten la salida al desmarcar.

| Tema y gesto de entrada | Toque | Marcador de carga FULL | Me gusta | Fondo y transporte |
|---|---|---|---|---|
| Cupertino · ascenso corto | Velo uniforme al 7 % | Respira 1 700 por sentido | Solo resorte | Portada difuminada con deriva de 26 s en FULL compatible, solo mientras suena (acumulativa, sin salto al reanudar). La portada nítida se reduce a 82 % al pausar. |
| Mono · corte tipográfico | Filete de 1 dp al 55 % | Fijo | Solo resorte | Base lisa de MINIMAL, sin ciclo propio. Aquí MINIMAL es el nombre del diseño del reproductor. |
| Vinilo · giro residual | Tres discos cálidos y borde fino | Barrido de acento al 10 % en 2 800 | Un surco fino | Degradado vertical fijo. El disco gira 200°/s y frena con gentle. |
| Neón · encendido breve | Un anillo de acento con halo de 6 dp | Barrido al 12 % en 1 600 | Anillo (con halo solo en FULL) | Resplandor radial y portada reactiva con la amplitud suavizada (τ = 220 ms), solo mientras suena. PlayPauseButton crece hasta 12 % con halo doble cuyas opacidades parten de cero. |
| Dinámico · expansión | Mancha del color vibrante al 18 % | Barrido vibrante al 14 % en 2 000 | Disco del color del control | IMMERSIVE usa portada difuminada si puede. Cuando se muestra la malla, el audio acelera sus focos hasta ×2,2 en FULL. |
| Tinta · absorción | Mancha irregular de 48 puntos con núcleo | Respira 2 600 por sentido | Mancha de 32 puntos en lugar del anillo | Bloques BENTO, sin deriva propia. |

## Degradación efectiva

`theme/OndaraTheme.kt` activa `reduced` también en MINIMAL. `PerformanceTier.isLite` incluye LIGHT y MINIMAL. La preferencia de reducir prevalece en cualquier nivel. Las cuatro banderas de `MotionPolicy.budget` se leen en orden decorativo, continuo, rico y reactivo al audio.

| Modo | Banderas | Toque, entrada y confirmación | Carga, barra y ambiente |
|---|---|---|---|
| FULL | Sí / sí / sí / sí | Firma completa | Carga según tema, onda viajera y ambiente durante reproducción donde se habiliten |
| LIGHT | Sí / no / no / no | Medio paso y recorrido, sin giro ni escala de entrada. Un frente Ondara, Vinilo sin borde, Neón sin halo de toque, Tinta con 24 puntos. Me gusta con una sola capa. | Carga fija, onda de fase fija con transición de nivel, fondos sin deriva. El disco de Vinilo aún gira. |
| MINIMAL | No / no / no / no | Sin firma, escala de presión, entrada ni latido | Marca completa, carga fija, barra recta y ambiente quieto |
| Movimiento reducido | No / no / no / no | Igual que MINIMAL para la firma. Navegación inmediata y resortes funcionales generales sustituidos por tween de 150 ms | Sin ciclos decorativos. Se conservan posición, etiquetas y estado. El nivel de materiales se decide aparte. |

STANDARD (Spotify y temas del editor sin carácter) y `motion.signature = 0` desactivan las cuatro banderas. Algunos componentes anteriores consultan directamente `lite` o `reduced`. Véanse las excepciones en la revisión.

## Barra de calidad para entregar

- **Fotogramas.** Sostener al menos 60 fps en gama media (16,67 ms por cuadro, 8,33 a 120 Hz). Ejecutar ScrollBenchmark y StartupBenchmark de `:benchmark`. Inspeccionar trazas al arrastrar, cambiar portada y alternar pausa. Evitar recomponer pantallas por fase y crear objetos en el dibujo continuo.
- **Energía.** Tras asentarse la pausa, comprobar durante 30 s que ningún efecto ambiental pide cuadros. Repetir con la app oculta y al volver. Una carga visible puede continuar hasta resolverse.
- **Audio.** Consumir la señal existente, limitada a 0…1. `AmplitudeSmoother` avanza con `1 − exp(−Δt/220 ms)`. Probar silencio, picos, espera de datos y pérdida de cuadros. El nivel visual nunca debe alterar la ruta ni la calidad del audio.
- **Accesibilidad.** Máximo 3 destellos en cualquier ventana de un segundo. Revisar capturas con picos repetidos y cambios de portada, incluidos rojos y áreas grandes. El filtro por sí solo no certifica el límite. Verificar contraste del texto normal de al menos 4,5 a 1, control por teclado o lector, estado reconocible sin animación y reducción activada durante un efecto.

## Revisión e integración

Codex propuso este documento, los prototipos de [`prototypes/`](prototypes/) y una revisión crítica
([`REVISION.md`](REVISION.md)). Claude integró en los módulos y resolvió: la firma interrumpida de Me gusta, el halo
de Neón con umbral y la amplitud sin suavizar del reproductor Neón, la onda ausente en MOCHY, el reloj que seguía al
arrastrar, la deriva de Cupertino en pausa, el asentamiento distinto al del splash, las asignaciones por fotograma de
la entrada escalonada y del halo Neón, el canal del toque que se animaba sin dibujarse, el campo `signature` sin uso y
el fundido de la malla con movimiento reducido en oscuro. Quedan como propuestas (sin cambio en esta versión): la
paleta animada en composición del tema Dinámico y los degradados del fondo en malla para API < 33, que existían antes.
