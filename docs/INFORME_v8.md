# Informe v8 — Ondara al estilo Mochy

Rama `feat/v8-mochy`, creada desde `feat/v7-motor-audio` @ 20d170b. Todo son commits locales, sin push. Las
partes adaptadas de Mochy Music (GPL-3.0) llevan la línea de crédito en la cabecera de cada archivo. «Mochy» no
aparece en la interfaz. No se integró `modules/applemusic`, `monochrome` ni `jiosaavn`, y no se usan las
imágenes del tutorial de Mochy.

## 1. APK

`app/build/outputs/apk/debug/app-debug.apk` (32 MB, debug), compilado desde 5228889 + este informe.

## 2. Tareas

| Ola | Tarea | Responsable | Estado | Commit |
|---|---|---|---|---|
| 0 | Preparación, créditos, campos de perfil, sonda de desenfoque | Claude | hecha | cade624, 9c34e54, a8825e8 |
| 1 | Reproductor Cupertino limpio | Codex + Claude | hecha (velo adaptativo en vez de atenuar al 40 %) | 3a3eb4a |
| 1 | Descargas fiables | Codex | hecha | 647e2de |
| 2 | Rendimiento por nivel (FULL/LIGHT/MINIMAL), desactivar desenfoque, Dual-Kawase | Codex + Claude | hecha | 565d1d9 |
| 2 | Onboarding v8 (REF 9) | Claude | hecha | 4cdce7f |
| 3 | Reproductor Ondara (`PlayerLayout.MOCHY`) | Codex | hecha | 3ce8af1 |
| 3 | Navegación: píldora, hub «Ondara», minirreproductor | Codex + Claude | hecha | 109a30f |
| 3 | Búsqueda con la interfaz del tema Ondara | Claude | hecha | 56a4a84 |
| 3 | Inicio con la interfaz del tema Ondara | Claude | hecha (sin collages 2×2) | a293ba5 |
| 3 | Tutorial interactivo sobre el reproductor real | Claude | hecha | edf90ed |
| 3 | Laboratorio de audio, parte 1: inventario, página, velocidad/tono, sala, 8D, sonoridad, volumen exponencial, visualizador | Codex + Claude | hecha | 63d8588 |
| 3 | Laboratorio de audio, parte 2: AudioPass, espacial/Atmos, AutoEQ, orden de fuentes, escenario 3D, mezclador, transiciones | Codex + Claude | hecha (mezclador y medición parciales) | af8191f |
| — | Detekt y lint en verde | Claude | hecha | 5228889 |

Codex (gpt-6.2-astra, esfuerzo alto) se quedó sin cupo en cinco tareas, siempre a mitad o al final. Claude
commiteó lo que quedaba sin commit, resolvió los conflictos, compiló y probó. El detalle está en `PROGRESS.md`
y en `.codex-tasks/presupuesto.md`. La equivalencia opción por opción del laboratorio de audio está en
`AGENT.md`, sección «Laboratorio de audio v8: equivalencias»; las decisiones de diseño, en las decisiones 96–108.

## 3. Métricas

- **Tests**: 709 pruebas unitarias, Robolectric y Roborazzi en 26 módulos, sin ningún fallo
  (`testDebugUnitTest` y `test` de los módulos JVM). Las más importantes: `core/domain` 99, `playback` 89,
  `feature/player` 85, `source/spotify` 53, `feature/settings` 50, `source/resolver` 43.
- **Laboratorio de audio**: cada efecto entra y sale sin saltos (paso máximo < 0,03 entre muestras), nunca
  supera 0 dBFS con el limitador y el escenario 3D conserva la frecuencia (440 Hz ± 1 cruce por segundo)
  (`EffectsEngineTest`, `LabDspTest`).
- **Contraste**: el reproductor Cupertino exige ≥ 4.5:1 (`CupertinoPlayerContrastTest`).
- **Detekt**: 0 incidencias. Las supresiones llevan su motivo en un comentario: tablas planas `Nav → ruta`,
  `when` de eventos, el bucle de copia de descargas y el bucle de fundido.
- **Lint** (`:app:lintDebug`): 0 errores y 49 avisos. Los 21 errores que se arreglaron venían de v7: offload sin
  `@RequiresApi(29)`, opt-in de Media3, el locale leído fuera de Compose y un falso positivo en
  `dispatchKeyEvent`.
- **Rendimiento en teléfono**: sin medir. Las metas están en la decisión 98 (arranque en frío < 1 s / < 2 s,
  fotogramas lentos < 5 % / < 10 %) y se medirán con `:benchmark` y JankStats.

## 4. Prueba de descargas

`DownloadTransferTest` (playback) simula el servidor y comprueba que:
- tras un 403 se renueva la URL sin repetir el prefijo ya escrito;
- se reanuda desde el último byte escrito con una petición por rango;
- una respuesta truncada no se marca como completa, porque se verifica la longitud final;
- cancelar borra los fragmentos parciales;
- lo descargado se reproduce sin abrir la fuente que resuelve URLs, es decir, sin conexión.

La auditoría previa a la corrección está en `docs/bugs/DESCARGAS_v8.md`. Sigue pendiente un límite: una
playlist remota descarga solo lo cargado en la vista (unas 500 canciones) y no sigue la continuación.

## 5. Capturas

En `docs/verificacion/v8/`: onboarding, reproductor Ondara, búsqueda e inicio en claro y oscuro, tutorial
(nota, reproductor y página completada) y laboratorio de audio (portada, efectos y las siete pantallas de
salida en claro y oscuro).

## 6. Lo que no se verificó en un dispositivo

No hay teléfono ni adb en este equipo. Todo se verificó con tests JVM, Robolectric y capturas Roborazzi.
Queda por probar en un teléfono real:
- El audio real del laboratorio: velocidad y tono con Sonic, sala, 8D, sonoridad, volumen exponencial,
  escenario 3D y buses del mezclador, a oído y con latencia real.
- El códec Bluetooth negociado en AudioPass (Android 13+, permiso `BLUETOOTH_CONNECT`), la detección del
  espacializador y de los decodificadores Atmos (E-AC3 JOC, AC-4), y CrossMix entre canciones reales.
- Los gestos del reproductor y del tutorial con el dedo: mantener y deslizar la portada, y la letra.
- Las métricas de arranque y fotogramas de la decisión 98, y la sonda de desenfoque en gama baja.
- Las descargas con la red real de YouTube Music (URL caducada, cambio de red, falta de espacio).

## 7. Pendiente y riesgos

- Inicio: faltan los collages 2×2 de las listas de la comunidad (no hay portadas de sus canciones).
- Tutorial: la tarjeta de letra queda cortada abajo dentro del marco; Mochy desplaza la cámara.
- Mezclador: medidores de nivel por bus sin LUFS y ranuras fijas. El editor de scripts (LiveprogEditor) queda
  excluido porque depende de un motor externo.
- Presets de cadena FX con nombre: no hay almacenamiento en esta entrega.
- Pruebas en este equipo: con poca RAM, Gradle se quedó colgado una vez tras una compilación larga. Sin otra
  carga, los tests de `:app` pasan en ~70 s.
