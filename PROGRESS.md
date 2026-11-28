# PROGRESS v5 — audio profesional, velocidad, búsqueda en vivo y gestos

Rama: `feat/v5-audio-velocidad` (desde `main`, que ya contiene `feat/v4-ajustes` + el release 0.1.1).
Briefs y logs de Codex: `.codex-tasks/` · presupuesto: `.codex-tasks/presupuesto.md`.

## Olas
| Ola | Tareas | Estado |
|---|---|---|
| 1 | perf-arranque (astra/high), audio-calidad (sol/high) | en curso |
| 2 | eq-dsp (astra/high), busqueda (sol/medium) | brief eq-dsp listo |
| 3 | eq-integracion, video-modo | pendiente |
| 4 | eq-ui, ui-blur-swipe | pendiente |

`eq-motor` se partió en `eq-dsp` + `eq-integracion` (regla del 60 %: estimado > una sesión).

## Hecho
- Contrato compartido: `core/model/AudioEffects.kt`, `core/domain/AudioEffectsController.kt` (commit 1bad74b).
- Diagnóstico de los 6 s con `LivePerfTest` (ver brief perf-arranque).

## Siguiente paso exacto
Esperar a que terminen perf-arranque y audio-calidad → revisar, compilar, integrar → lanzar eq-dsp + busqueda.
