# Revisión final B1 (Codex, gpt-6.3-astra, solo lectura)

Revisión cruzada del diff completo antes de publicar. Debajo, el informe tal cual y después la resolución.

### Importante

1. **El movimiento reducido no se actualiza durante la ejecución.** `core/designsystem/.../theme/OndaraTheme.kt:98-103` y `component/Signature.kt:263-293`. La escala de animaciones del sistema se consulta una sola vez mediante `remember`. Si se activa la reducción con la aplicación abierta, los nuevos bucles manuales de `withFrameNanos` pueden continuar hasta recrear la actividad. Además, `icon/OndaraBrand.kt:76-84` ignora cambios posteriores de `reduced` porque utiliza `LaunchedEffect(Unit)`.

2. **El botón de Neón sigue solicitando fotogramas durante el buffering.** `feature/player/.../PlayerControls.kt:82` y `core/designsystem/.../component/Effects.kt:96`. El botón recibe `isPlayingOrBuffering` y utiliza ese mismo valor para activar el suavizador de amplitud. Una espera de red prolongada mantiene el bucle activo sin reproducción efectiva. Conviene separar el estado visual del botón del permiso para procesar audio.

3. **La prueba de destellos proporciona una garantía falsa de accesibilidad.** `core/designsystem/.../theme/MotionSignature.kt:36-40` y `src/test/.../theme/MotionSignatureTest.kt:120-133`. Los 0,7 Hz corresponden aproximadamente a la frecuencia de corte del filtro. Las frecuencias superiores siguen pasando atenuadas. La prueba comprueba amplitud y respuesta temporal, pero no cuenta destellos ni mide luminancia y superficie afectada. Tampoco demuestra el cumplimiento anunciado en `release-notes/v0.3.17.md:6`.

4. **Los nuevos relojes introducen asignaciones repetidas por fotograma.** `core/designsystem/.../component/Signature.kt:269-275,286-292`. Ambos bucles construyen lambdas con capturas dentro de `while (true)`. El bytecode local de `rememberAmbientClock` confirma que la construcción queda dentro del bucle. En Neón, además, se mantienen tres suavizadores independientes para la misma señal (`FullPlayer.kt:297,324` y `Effects.kt:96`). Conviene reutilizar las funciones de fotograma y compartir la amplitud suavizada.

### Menor

5. **El splash puede desaparecer antes de completar el trazado.** `app/src/main/kotlin/app/ondara/MainActivity.kt:355-359` y `app/src/main/res/drawable-v31/splash_mark_animated.xml:16-29`. La salida comienza inmediatamente cuando Android entrega la vista y dura 240 ms, sin considerar cuánto lleva ejecutándose el vector de 820 ms. En arranques rápidos puede cortarse incluso antes de terminar el trazo de 640 ms.

6. **La animación de «Me gusta» también se dispara al cambiar de canción.** `core/designsystem/.../component/Signature.kt:311-338` y `feature/player/.../PlayerViewModel.kt:105-108`. Se recuerda únicamente el booleano anterior. Al pasar de una canción sin marcar a otra ya favorita, el reproductor puede mostrar la confirmación de un «Me gusta» que el usuario no acaba de realizar.

7. **`signature = 0` no desactiva todas las animaciones decorativas.** `core/designsystem/.../component/Controls.kt:451-456`, `component/Effects.kt:223-226` y `feature/player/.../CupertinoPlayerBackdrop.kt:38-40`. Los marcadores de carga, el reloj de la malla y la deriva de Cupertino omiten el presupuesto decorativo. Contradice el contrato declarado en `theme/ThemeSpec.kt:188-189`.

8. **Las capturas nuevas no ejercitan los fondos que pretenden verificar.** `feature/player/src/test/.../ThemeMotionScreenshotTest.kt:60-64`. La canción de prueba carece de `thumbnailUrl`. Esto desactiva el fondo vivo de Ondara (`OndaraPlayerBackdrop.kt:46-48`) y la deriva de Cupertino (`CupertinoPlayerBackdrop.kt:38`). Las aserciones comprueban el presupuesto, pero estas rutas visuales quedan sin cobertura.

9. **Las notas de versión prometen una desactivación incorrecta con ahorro de batería.** `release-notes/v0.3.17.md:8` y `core/domain/.../perf/GovernorPolicy.kt:79`. El ahorro fuerza como mínimo LIGHT, que conserva efectos decorativos, y respeta la selección manual FULL.

Revisión estática en solo lectura. No ejecuté compilaciones, pruebas ni mediciones en dispositivo.
## Resolución

1. **Movimiento reducido en vivo** — corregido. `rememberReduceMotion()` observa `ANIMATOR_DURATION_SCALE` con un
   `ContentObserver` y se actualiza sin recrear la actividad; `OndaraBrandMark` reacciona a `reduced` y se completa al
   instante si se activa durante el trazo.
2. **Neón en buffering** — corregido. El suavizador del botón exige además `LocalPlaybackActive` (sonido real); el
   icono sigue mostrando «pausa» durante el buffering, pero ya no pide fotogramas.
3. **Garantía de destellos** — corregido el alcance. Comentarios y notas ya no afirman cumplimiento: el filtro es una
   cota de diseño (una cuadrada de 3 Hz sale con < 0,4 de pico a pico, probado) y la verificación real de WCAG 2.3.1
   queda pendiente en dispositivo.
4. **Asignaciones por fotograma** — corregido. Los dos relojes reutilizan una sola lambda para todo el bucle. Los tres
   suavizadores de Neón se mantienen: cada uno cuesta una multiplicación por fotograma sin asignar memoria, y
   compartirlos exigiría un `CompositionLocal` nuevo en todo el árbol del reproductor; no compensa.
5. **Splash cortado** — corregido. La salida espera a que termine el trazo del vector (`iconAnimationStartMillis` +
   duración, como mucho 820 ms) antes de los 240 ms de fundido.
6. **Me gusta al cambiar de canción** — corregido. El estado lleva `favoriteSongId` y `likeBurst(..., key)` solo celebra
   cambios sobre la misma canción.
7. **`signature = 0`** — aclarado el contrato en `ThemeSpec`: el valor gobierna los efectos de firma nuevos. Los fondos
   vivos y los marcadores de carga existían antes y siguen el nivel de rendimiento y el movimiento reducido; atarlos a
   la firma quitaría efectos a Spotify y a los temas del editor (carácter STANDARD).
8. **Capturas sin portada** — no aplica en Robolectric: sin red Coil no carga la imagen y esas rutas no se pintarían
   igualmente. Las capturas verifican presupuesto y aspecto estático; el fondo vivo y la deriva quedan pendientes de
   comprobar en dispositivo.
9. **Notas y ahorro de batería** — corregidas: el ahorro pasa a LIGHT (efectos reducidos), no los desactiva.
