# PROGRESS v8 — Ondara al estilo Mochy (onboarding, interfaz, laboratorio de audio, rendimiento, descargas)

El prompt se llama «v6 Mochy», pero el repositorio ya tiene v6 (modo ligero, audio local) y v7 (motor de audio).
Para no confundir versiones se trabaja como **v8**:
- Rama `feat/v8-mochy`, creada desde `feat/v7-motor-audio` @ 20d170b (la más reciente; contiene v5, v6 y v7).
- Verificación en `docs/verificacion/v8/` (`docs/verificacion/v6/` ya existe y es de v6).
- Progreso anterior: `docs/PROGRESS-v7.md`.

Referencias: `docs/referencias/ref9_onboarding_mochy.png` y `ref10_interfaz_mochy.png`. Código de Mochy clonado en
`~/ref-mochy` (realidkroo/Mochy-Music @ fda4661, GPL-3.0).

## Organización
- Codex se lanza con el orquestador T3 (`delegate_task`, worktree aislado, máx. 2 a la vez). Si Codex se queda sin
  cupo a mitad de una tarea, Claude la termina en ese momento (no se espera el reinicio).
- Gradle solo lo ejecuta Claude, de a una compilación (`--max-workers=1`).
- Briefs en `.codex-tasks/v8-*.md` (ignorados por git); presupuesto en `.codex-tasks/presupuesto.md`.
- Sin teléfono: **no hay `adb`** en este equipo. Lo que necesita dispositivo (app real de Mochy, modo avión,
  métricas reales) queda sin verificar y se trabaja con el código de Mochy, REF 9 y REF 10.

## Decisiones de partida
- `DeviceTier` del prompt = `PerformanceTier` existente (FULL/LIGHT/MINIMAL, v6) con su gobernador JankStats; no se
  duplica: ALTO = FULL, MEDIO = LIGHT, BAJO = MINIMAL.
- El reproductor del tema Cupertino es el layout `IMMERSIVE` (`FullPlayer.kt`).

## Olas
| Ola | Tarea | Responsable | Estado |
|---|---|---|---|
| 0 | preparación, créditos (cade624), campos de perfil (9c34e54), sonda de blur (a8825e8) | Claude | hecha |
| 1 | cupertino-player | Codex gpt-6.2-sol / medium + Claude | hecha (merge, 3a3eb4a): Claude cambió la portada atenuada al 40 % por un velo adaptativo (20 % salvo portadas claras) |
| 1 | descargas | Codex gpt-6.2-astra / high | hecha (merge 647e2de): URL fresca ante 403/410, rangos, verificación de longitud, pausa/reanudar, sin espacio; auditoría en `docs/bugs/DESCARGAS_v8.md` |
| 2 | rendimiento | Codex gpt-6.2-astra / high + Claude | hecha (5b90fcc + merge 565d1d9): Codex se quedó sin cupo a mitad; Claude rescató el trabajo sin commit, lo terminó y resolvió conflictos |
| 2 | onboarding | Claude | hecha: Codex se quedó sin cupo antes de empezar; Claude lo escribió (tarjeta de identidad, sonda de desenfoque, importación, versión corta «bienvenido de nuevo»). Capturas `docs/verificacion/v8/onboarding_*.png` |
| 3 | tema-reproductor | Codex gpt-6.2-astra / high | hecha (merge 3ce8af1): layout `MOCHY` («Ondara») por defecto en el tema Ondara; gestos en `docs/agentes/v8-tema-reproductor-inventario.md`. Codex se quedó sin cupo justo al terminar; Claude revisó y probó (80 tests) |
| 3 | tema-navegacion | Codex gpt-6.2-astra / high | hecha (merge 109a30f): píldora Inicio/Buscar/Biblioteca/Ondara, hub «Ondara», minirreproductor. Codex sin cupo antes de compilar; Claude resolvió el conflicto en `Controls.kt`, compiló y probó. Novedades y Radio quedan en el menú de cuenta hasta tema-inicio |
| 3 | tema-busqueda | Claude | hecha (56a4a84): Codex sin cupo hasta las 9:39; Claude la hizo. Capturas `search_mochy_*.png` |
| 3 | tema-inicio | Claude | hecha (a293ba5): héroe, secciones, Novedades y Radio dentro de Inicio. Capturas `home_mochy_*.png` |
| 3 | tutorial interactivo | Claude | hecho (edf90ed): 3 páginas de gestos sobre el reproductor real en un marco de teléfono; desde el onboarding y Ajustes → «Ver tutorial». Capturas `tutorial_1_*.png` |
| 3 | audio-lab-efectos | Codex gpt-6.2-astra / high + Claude | hecha (merge 63d8588): inventario, página del laboratorio, velocidad/tono, sala, 8D, sonoridad, volumen exponencial, visualizador. Codex sin cupo; Claude commiteó lo pendiente, resolvió 6 conflictos y enlazó las pantallas de salida |
| 3 | audio-lab-salida | Codex gpt-6.2-astra / high + Claude | hecha (merge af8191f): AudioPass, espacial/Atmos, AutoEQ, orden de fuentes, escenario 3D, mezclador, transiciones. Codex sin cupo; Claude revisó, compiló y probó, y reescribió las filas «parte 2» de AGENT.md según lo entregado |

## Siguiente paso exacto
Revisar y fusionar las dos tareas del laboratorio de audio (fusionar las filas de `docs/agentes/v8-audio-lab-salida.md`
en la tabla de `AGENT.md`). Después: DESIGN.md, informe final `docs/INFORME_v8.md`, compilación completa, tests, lint y detekt.
