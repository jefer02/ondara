Eres revisor independiente del cambio de Ondara (app Android). Estás en modo SOLO LECTURA: no modifiques nada, no
hagas commits. Revisa todo el trabajo sin confirmar: `git status --short` y `git diff` (archivos modificados) más los
archivos nuevos sin seguimiento (excepto `CONTEXTO_IA.md`, que es local). El cambio añade una identidad visual
(`branding/`, íconos y splash en `app/src/*/res`, notificación, widget en `playback/src/main/res`) y un lenguaje de
movimiento por tema (`core/designsystem/.../theme/MotionSignature.kt`, `component/Signature.kt`, `icon/OndaraBrand.kt`,
cambios en `Controls.kt`, `Effects.kt`, `Basics.kt` y en `feature/player`, `feature/home`, `feature/account`).

Busca y reporta, con archivo y línea, solo problemas reales:
1. Archivos sensibles (claves, keystores, local.properties, .env, tokens, logs, informes de fallos) o datos personales.
2. Referencias rotas (recursos, drawables, colores, estilos inexistentes; manifiesto; temas v31).
3. Restos del ícono antiguo (onda de trazo coral #FF6B57 / turquesa #7FD6D0 sobre #071A20) en recursos o pantallas de identidad.
4. Activos con licencia dudosa.
5. Errores en los vectores (VectorDrawable/AnimatedVectorDrawable: atributos, pathData, trimPath, colores) y en el ícono adaptativo.
6. Animaciones sin variante LIGHT o MINIMAL, o que ignoren el movimiento reducido; bucles continuos que sigan en pausa o en segundo plano.
7. Regresiones de rendimiento: lecturas de estado fuera de la fase de dibujo que provoquen recomposición por fotograma, asignaciones por fotograma, desenfoques anidados.
8. Cualquier cosa que no encaje con las convenciones del proyecto (AGENT.md, DESIGN.md: textos y comentarios en español, Compose sin Material 3, áreas táctiles de 48 dp, TalkBack).
9. Errores de lógica (p. ej. tema de arranque, salida del splash, sustitución del ícono de notificación de Media3).

Responde en español con una lista priorizada (bloqueante / importante / menor). Si algo está bien, no lo listes.
