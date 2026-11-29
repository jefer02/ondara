# PROGRESS v5 — audio profesional, velocidad, búsqueda en vivo y gestos

Rama: `feat/v5-audio-velocidad` (desde `main`, que ya contiene `feat/v4-ajustes` + el release 0.1.1).
Briefs y logs de Codex: `.codex-tasks/` · presupuesto: `.codex-tasks/presupuesto.md`.

## Olas
| Ola | Tareas | Estado |
|---|---|---|
| 1 | perf-arranque (astra/high), audio-calidad (sol/high) | integradas (54c4ece) |
| 2 | eq-dsp, busqueda | hechas por Claude (d1394fa, 0cc6f3a) |
| 3 | eq-integracion, video-modo | hechas por Claude (4ea5ab6, e59f542) |
| 4 | ui-blur-swipe, eq-ui | hechas por Claude (0a75a7f, 9193249, d2f65c6) |

`eq-motor` se partió en `eq-dsp` + `eq-integracion` (regla del 60 %: estimado > una sesión).

## Hecho
- Contrato compartido: `core/model/AudioEffects.kt`, `core/domain/AudioEffectsController.kt` (commit 1bad74b).
- Diagnóstico de los 6 s con `LivePerfTest` (ver brief perf-arranque).

## Cuota de Codex agotada (10:00, se renueva 14:36)
perf-arranque se cortó al final (sin `turn.completed`: tokens reales desconocidos); Claude lo integró.
El usuario autorizó usar tokens de Claude: el resto lo hace Claude directamente en la rama.

## Verificación final
- `./gradlew test`: verde (todos los módulos).
- `detekt`: verde. Roborazzi regrabado módulo a módulo. `:app:lintDebug` y `:app:assembleDebug`: verdes (APK de 27 MB).
- Sin teléfono ni `adb` en este entorno: nada se probó en un dispositivo.

## Siguiente paso exacto
Ninguno pendiente en v5. Para el usuario: instalar el APK de depuración y medir en el teléfono los tiempos de la
tabla de AGENT.md (canción nueva, siguiente canción, canvas). Revisar también los gestos y el desenfoque a 60 fps.

- cdfc1c8 vídeo centrado en modo vídeo; corazón de favoritos en Cine; «No me interesa» al menú.

- Orientación: teléfonos solo en vertical; tabletas (≥ 600 dp) libres; la pantalla completa del vídeo sigue girando a horizontal.
