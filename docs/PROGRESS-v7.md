# PROGRESS v7 — motor de salida de audio profesional

Rama: `feat/v7-motor-audio` (desde `feat/v6-ligero-audio-local` @ ecf74e8, la más reciente con el driver USB de v6).
Briefs: `.codex-tasks/v7-*.md` (ignorados por git). Progreso v6: `docs/PROGRESS-v6.md`.
Codex se lanza con el orquestador T3 (`delegate_task`, worktree aislado, máx. 2 a la vez). Gradle solo lo ejecuta
Claude, serializado (`flock /tmp/ondara-gradle.lock`, `--max-workers=1`).

## Preparación (0.3)
- Auditoría: `docs/audio/AUDITORIA_driver_v6.md`. Se conserva el motor usbfs (no libusb: mismo `ioctl` por debajo,
  ~25 000 líneas menos). Se corrige la ventana del feedback (anclada al último ritmo, deriva), faltan ADPF, ppm,
  nivel del búfer, UAC3 compatible, quirks, hash, volumen en dB y teclas vía MediaSession.
- Teléfono: **no hay `adb`** en este equipo (ni teléfono conectado). Sin `dumpsys`: las rutas reales del teléfono
  quedan sin medir.
- Interfaces compartidas: f8324ad (`core/domain/.../audio/engine`: `OutputEngine`, `OutputMode`, `PcmFormat`,
  `OutputCapabilities`, `VolumeControl`, `PreampConfig`, `OutputConfig`, `SignalPathReport`).

## Decisión de arquitectura del DSP
El DSP nuevo (SRC libsoxr VHQ, volumen por software, limitador true-peak ×4, dither TPDF + noise shaping y
cuantización) es **C++ nativo** en `:core:dsp`, en `double`, con una sola llamada JNI por bloque desde el hilo de
Media3 (nunca desde el hilo USB). Ventajas: las mediciones (null tests, THD+N, true-peak, espectro del dither) se
ejecutan con `ctest` en el host sin Gradle y el coste en gama baja es mucho menor que en Kotlin. El EQ y efectos de
v5 (Kotlin, `double`) quedan delante; ReplayGain y preamp son una ganancia escalar antes del EQ.

## Presupuesto de tokens (estimado; método de v5: entrada ≈ archivos × 150, no cacheada ≈ × 5)
| Tarea | Responsable | Modelo / esfuerzo | Entrada est. | Salida est. | Real |
|---|---|---|---|---|---|
| driver-nucleo | Codex | gpt-6.2-astra / xhigh | ≈ 3,5 M (≈ 110 k no cacheada) | ≈ 60 k | |
| dsp-limpio | Codex | gpt-6.2-astra / high | ≈ 3 M (≈ 90 k no cacheada) | ≈ 70 k | |
| driver-bitperfect | Codex | gpt-6.2-astra / xhigh | ≈ 3 M | ≈ 50 k | |
| driver-volumen-hw | Codex | gpt-6.2-sol / high | ≈ 2 M | ≈ 35 k | |
| salidas-internas | Codex | gpt-6.2-sol / high | ≈ 2 M | ≈ 30 k | |
| ajustes-motor | Codex | gpt-6.2-sol / medium | ≈ 2,5 M | ≈ 40 k | hecha por Codex (2.º intento) |
| verificacion-audio | Claude | — | — | — | |
| Claude (auditoría, interfaces, revisión, integración) | Claude | Opus 5.5 | ≈ 1,5 M | ≈ 120 k | |

## Olas
| Ola | Tarea | Responsable | Estado |
|---|---|---|---|
| 0 | auditoría + interfaces | Claude | hecha (f8324ad) |
| 1 | driver-nucleo | Codex (6 commits) + Claude | hecha (cd89595, 080d984) — Codex llegó al límite de uso; la terminó Claude Code |
| 1 | dsp-limpio | Codex (5 commits) + Claude | hecha (b3b4cd9) — Codex llegó al límite en `dsp-limpio`; la terminó Claude Code |
| 2 | driver-bitperfect | Claude | hecha: hash, MD5 FLAC, gapless, SRC propio (ff342ad), mezclador de Android 14 como opción (ce699c1), cambio de frecuencia y seek sin soltar el DAC (d184d7d), DSD/DoP y DSD→PCM (ead922a) — Codex llegó al límite en `driver-bitperfect` (sin escribir nada); la terminó Claude Code |
| 2 | driver-volumen-hw | Claude (Codex sin cupo hasta las 14:21) | hecha (9114736) |
| 3 | salidas-internas | Claude | hecha (7b93469) — Codex llegó al límite en `salidas-internas` (sin escribir nada); la terminó Claude Code |
| 3 | ajustes-motor | Codex (gpt-6.2-sol / medium) + Claude | hecha (merge cff5d65, cc86674) — falló una vez por el límite, se reanudó y Codex la terminó; Claude añadió avisos honestos y cableado |
| 4 | verificacion-audio | Claude | hecha en host (MEDICIONES_v7.md §1–7); sin teléfono ni DAC |

## Hecho por Claude mientras corre la ola 1
- 5f5ba3c: `OutputPolicy` (bit-perfect/directo/procesado/sistema, SRC al múltiplo entero, DSD), `planGain`
  (preamp y ReplayGain por hardware sin romper el bit-perfect en silencio), `VolumeCurve`, cuantización 1/256 dB,
  arranque seguro y `SignalPathBuilder`. 18 tests JVM en verde.
- 58945ee: `AudioEngineSettings` + `AudioEngineSettingsStore` (`files/audio_engine.json`), configuración por salida.
- Briefs listos: `v7-driver-volumen-hw`, `v7-driver-bitperfect`, `v7-salidas-internas`.

## driver-nucleo: reparto
- Codex: feedback anclado al nominal + EMA y ppm, controles sin lock por eventfd, ADPF en hilo auxiliar, stats,
  xxHash64 canónico (C++ y Kotlin), UAC3 compatible, Clock Selector, relectura UAC1, quirks JSON (TEAC UD-301 de
  ALSA), corpus de 6 descriptores, estrés SPSC 10⁷ bytes y 10⁶ paquetes sin error acumulado.
- Claude: revisión línea por línea; corregido que una URB con error dejaba de contar para la posición (el final de
  pista se habría quedado esperando); hash verificado contra una implementación de referencia de XXH64; README de
  tiempo real; refactor para detekt; integración.

## driver-volumen-hw (Claude)
Feature Unit en dB, `DacVolumeController` (arranque seguro, coalescencia, offset de preamp por hardware, recuerdo
por DAC), `DacVolumePlayer` (sesión remota → `VolumeProviderCompat` absoluto, comprobado en el bytecode de Media3
1.11.1), 8 tests nuevos.

## driver-bitperfect: verificación (Claude, Codex sin cupo)
- Hilo USB: puntos de control exactos por fotograma (`hash_checkpoint.h`, seqlock de un escritor, sin locks ni
  asignaciones); `publishIfReached` para el punto final pedido con el anillo vacío; posición con release/acquire
  para que "N ya sonó y el hash no llegó a N" signifique de verdad un hueco (URB con error).
- `BitPerfectVerifier`: hash de lo decodificado frente al del bus cada ~5 s y al final; MISMATCH definitivo.
  Hash activo por defecto; sin él no se informa verificación.
- `FlacMd5Check`: MD5 de STREAMINFO frente al PCM decodificado, solo con la pista entera desde el principio.
- Tests: ctest 2/2 (nuevo caso), 6 del verificador, 4 de MD5 (vector de hashlib), 2 de extremo a extremo con un
  endpoint USB simulado (`HashingIsoStream`): VERIFIED y, con un bit cambiado, MISMATCH.

## dsp-limpio: reparto
- Codex: libsoxr 0.1.3 CR64 vendorizado (LGPL, FIFO preasignadas), cadena double (ganancia, SRC VHQ, volumen con
  rampa, limitador true-peak ×4 con anticipación de 1,5 ms, TPDF y conformado Lipshitz/Shibata), JNI con búferes
  directos, medidor host (7 ctest).
- Claude: revisión línea por línea (detector ×4 con margen cos(π/8), mínimo deslizante, ataque ≤ ventana, TPDF,
  realimentación del error, drenaje de colas). Corregido: el SRC no activaba el limitador (los sobrepicos entre
  muestras se habrían recortado al cuantizar). README, detekt, integración.
- Mediciones host: nulo bit a bit en 4 formatos; true-peak ≤ −1,61 dBTP; THD+N 44,1→96 −214,9 dB; imagen
  < −214 dBc; banda eliminada ≤ −204,8 dBc; dither sin correlación (|r| < 0,003); 3,5 % de tiempo real; 0
  asignaciones en `process`.

## salidas-internas y resto de driver-bitperfect (Claude, 11:53–12:24)
- Media3 1.11 no aplica procesadores propios con salida float y entrada de alta resolución, y en la ruta entera todo
  pasa por `ToInt16PcmAudioProcessor` (bytecode). Por eso la ruta HQ interna es una etapa (`CleanDspStage`) delante
  del sink float, con su propio recorte gapless, no un `AudioProcessor`.
- `InternalOutputs` (dominio, 9 tests), `InternalOutputRoute` (mezclador, salida directa, sin códec BT),
  `CleanDspStage` (3 tests: 60 troceos aleatorios con colas y recorte, marcas de tiempo, seek).
- `UsbDirectSession.retune` + seek sin soltar el DAC (3 tests).
- DSD: `DsdExtractor` (DSF/DFF → DoP, 5 tests), `DsdToPcm` C++ (4 ctest: ganancia 0,00 dB, ≥ 100,9 dB desde
  24 kHz, silencio −335 dBFS, DSD128), protección DoP en el controlador propio.
- APK debug compila; `libondara_dsp.so` arm64 con los 5 símbolos JNI de DSD y alineación de 16 KiB.

## ajustes-motor: integración (Claude, 15:00–15:15)
- Revisión de la pantalla de Codex: la ruta solo muestra datos publicados; correcto. Faltaba que la reproducción
  leyera varios ajustes. Cableado: búfer USB → `IsoStreamConfig.bufferMs`, modo «Sistema» del DAC → sin
  controlador propio, preamp por hardware → `DacVolumeController.setOffset`. Avisos en pantalla para ReplayGain,
  URB, volumen Software HQ/Fijo y preamp digital en el DAC.
- detekt (complejidad de `signalPathUi` y `engineOutputs`, espaciado en `Navigation.kt`) corregido.
- Tests: playback 84, domain 93, settings 30 (incluye 6 capturas Roborazzi verificadas), todos en verde.

## Checkpoint final (30-11-2026)
- v7 completa en `feat/v7-motor-audio`, commits locales, sin `git push`. Informe: `docs/INFORME_v7.md`.
- Worktrees de v7 borrados. Quedan dos de v6 con cambios sin commit (`t3-03c329ba`, `t3-82aff815`), sin tocar.
- APK: `app/build/outputs/apk/debug/app-debug.apk`.
