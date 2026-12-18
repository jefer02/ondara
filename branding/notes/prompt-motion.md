Eres colaborador de diseño de movimiento de Ondara. NO hagas commits ni push. Escribe SOLO en `branding/motion/`.

Contexto: la marca ganadora es «Espira» (`branding/concepts/RONDA3.md`, `branding/ondara-mark.svg`): una «O» que se
enrolla como la cresta de una ola; el splash traza la banda (640 ms lineal) y se asienta (180 ms).
Ya hay una primera implementación en Compose que debes leer antes de proponer nada:
- `core/designsystem/src/main/kotlin/app/ondara/core/designsystem/theme/MotionSignature.kt` (tokens, política
  FULL/LIGHT/MINIMAL, escalonados, coreografía de entrada por carácter, onda del progreso, suavizado de amplitud).
- `core/designsystem/src/main/kotlin/app/ondara/core/designsystem/component/Signature.kt` (respuesta al toque por
  carácter, Me gusta, reloj ambiental, amplitud suavizada).
- `core/designsystem/src/main/kotlin/app/ondara/core/designsystem/theme/Tokens.kt` (OndaraMotion existente).
- `core/designsystem/src/main/kotlin/app/ondara/core/designsystem/component/Controls.kt` (Skeleton, staggeredEntry, OndaraSlider con `wave`).
- `feature/player/src/main/kotlin/app/ondara/feature/player/OndaraPlayerBackdrop.kt` (fondo vivo).
- `core/designsystem/src/main/kotlin/app/ondara/core/designsystem/component/Effects.kt` (PlayPauseButton con halo Neón, MeshGradientBackground).
- Los JSON de `core/designsystem/src/main/assets/themes/` (campo `motion.character`) y `DESIGN.md`.

Tareas:
1. Escribe `branding/motion/MOTION.md` en español: principios (pocos y concretos), tokens (duraciones, curvas,
   resortes; usa los valores reales del código y señala dónde viven), coreografía (qué se mueve primero, escalonados,
   jerarquía), los momentos de firma del tema Ondara y cómo conectan con la marca, el carácter de movimiento de cada
   uno de los otros seis temas (Cupertino, Mono, Vinilo, Neón, Dinámico, Tinta) con lo que hace cada componente
   (toque, entrada, marcador de carga, Me gusta, fondo), y la tabla de degradación FULL / LIGHT / MINIMAL /
   movimiento reducido. Incluye la barra de calidad (fotogramas, energía, audio, accesibilidad ≤ 3 destellos/s).
2. Revisa críticamente la implementación: lista en `branding/motion/REVISION.md` problemas concretos con archivo y
   línea (rendimiento: lecturas fuera de la fase de dibujo, asignaciones por fotograma, bucles que no se detienen en
   pausa; incoherencias entre temas; cosas genéricas o que no aportan) y propuestas de mejora priorizadas.
3. Crea prototipos autocontenidos (HTML + canvas, sin dependencias externas) en `branding/motion/prototypes/`:
   `toque.html` (la respuesta al toque de los 7 caracteres, clic para probar), `progreso.html` (la onda del progreso
   en reproducción/pausa) y `splash.html` (el trazado de la marca con la línea central de `r3-espira-centerline.svg`).
No modifiques código Kotlin. Al final resume en pocas líneas.
