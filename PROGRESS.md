# PROGRESS v5 — audio profesional, velocidad, búsqueda en vivo y gestos

Rama: `feat/v5-audio-velocidad` (desde `main`, que ya contiene `feat/v4-ajustes` + el release 0.1.1).
Briefs y logs de Codex: `.codex-tasks/` · presupuesto: `.codex-tasks/presupuesto.md`.

## Olas
| Ola | Tareas | Estado |
|---|---|---|
| 1 | perf-arranque (astra/high), audio-calidad (sol/high) | integradas (54c4ece) |
| 2 | eq-dsp, busqueda | eq-dsp hecho por Claude (d1394fa) |
| 3 | eq-integracion, video-modo | pendiente |
| 4 | eq-ui, ui-blur-swipe | pendiente |

`eq-motor` se partió en `eq-dsp` + `eq-integracion` (regla del 60 %: estimado > una sesión).

## Hecho
- Contrato compartido: `core/model/AudioEffects.kt`, `core/domain/AudioEffectsController.kt` (commit 1bad74b).
- Diagnóstico de los 6 s con `LivePerfTest` (ver brief perf-arranque).

## Cuota de Codex agotada (10:00, se renueva 14:36)
perf-arranque se cortó al final (sin `turn.completed`: tokens reales desconocidos); Claude lo integró.
El usuario autorizó usar tokens de Claude: el resto lo hace Claude directamente en la rama.

## Siguiente paso exacto
eq-integracion (AudioEffectsControllerImpl en :playback) → busqueda → video-modo → ui-blur-swipe → eq-ui.
