# Informe v7 — motor de salida de audio profesional

Rama `feat/v7-motor-audio` (commits locales, sin `git push`). Fecha: 30-11-2026.
Detalle técnico: AGENT.md «Decisiones v7» (81–), `docs/audio/AUDITORIA_driver_v6.md`,
`docs/audio/MEDICIONES_v7.md`, `PROGRESS.md`.

## 1. Auditoría del driver de v6: qué se conservó y qué se reescribió

**Se conservó** el motor isócrono sobre usbfs (`iso_stream.cpp`, anillo SPSC `pcm_ring.h`), el parser UAC1/UAC2,
la apertura y liberación del DAC (`UsbDirectOutput.kt`), el reempaquetado bit a bit (`UsbDirectPcm.kt`) y el sink
de Media3. **No se usa libusb**: en Android sin root acaba en los mismos `ioctl` de usbfs y añadiría ~25 000 líneas
y un hilo de eventos más.

**Se corrigió** (era «No cumple» o «Parcial» en la auditoría):
- La ventana del feedback se comparaba con el último ritmo aceptado (podía derivar sin límite). Ahora se ancla al
  nominal (±1 %), con media exponencial y ppm publicadas.
- El hilo USB tomaba un mutex en pausa/flush. Ahora usa secuencia atómica + `eventfd`, sin locks.
- Se añadió ADPF desde un hilo auxiliar, las estadísticas (nivel del búfer, underruns, errores, carga) y UAC3 en
  modo compatible.
- El Clock Selector ahora conmuta, UAC1 relee el reloj y hay quirks en JSON por VID:PID.
- El volumen pasa de fracción lineal a dB (1/256 dB), con arranque seguro, recuerdo por DAC y teclas del sistema
  vía MediaSession.
- «Bit a bit» se deducía del formato. Ahora se mide con un hash en el hilo USB y el MD5 de FLAC.
- El gapless derivaba a Android las pistas con retardo/relleno. Ahora se recortan en el controlador propio y se
  continúa la sesión.
- Una frecuencia no admitida volvía a Android (SRC del sistema). Ahora la convierte Ondara.

**Se escribió nuevo**:
- `:core:dsp` (libsoxr VHQ, limitador true-peak ×4, TPDF con conformado, en `double`).
- `OutputPolicy`, el plan de ganancia y `SignalPathReport`.
- `ResamplingIsoStream`, `BitPerfectVerifier`, `FlacMd5Check` y `GaplessTrim`.

## 2. Tareas: hechas, parciales y pendientes

| Tarea | Quién | Estado |
|---|---|---|
| Auditoría + interfaces (ola 0) | Claude | Hecha |
| driver-nucleo | Codex (6 commits) + Claude | Hecha. **Codex llegó al límite en `driver-nucleo`; la terminó Claude Code** |
| dsp-limpio | Codex (5 commits) + Claude | Hecha. **Codex llegó al límite en `dsp-limpio`; la terminó Claude Code** |
| driver-volumen-hw | Claude (Codex sin cupo) | Hecha |
| driver-bitperfect | Claude | Hecha: hash, MD5, gapless, SRC propio, cambio de frecuencia sin soltar el DAC, DSD/DoP y DSD→PCM. **Codex llegó al límite en `driver-bitperfect`; la terminó Claude Code** |
| salidas-internas | Claude | Hecha. **Codex llegó al límite en `salidas-internas`; la terminó Claude Code** |
| ajustes-motor | Codex (gpt-6.2-sol) + Claude | Hecha. Codex escribió la pantalla, la navegación y los tests (3 commits; al primer intento falló por el límite y se reanudó una vez). Claude añadió los avisos de lo que aún no se aplica, cableó búfer/modo Sistema/preamp por hardware del DAC y simplificó para detekt |
| verificacion-audio | Claude | Hecha en host (`MEDICIONES_v7.md`); sin teléfono |

Claude revisó línea por línea todo lo de Codex y lo corrigió. Lo más relevante:
- Una URB con error dejaba de contar para la posición.
- El SRC no activaba el limitador.
- El SRC terminaba la pista antes de que sonaran sus colas.
- Un punto de control final con el anillo vacío daba un falso MISMATCH.
- La pantalla de ajustes guardaba opciones que la reproducción no leía (ReplayGain, búfer, URB, modo y preamp del
  DAC). Ahora las que se aplican están cableadas y las demás lo dicen en la pantalla.

## 3. Mediciones

Todas son de host (Linux x86-64) con el mismo C++ que va en Android, más tests JVM. Detalle en
`docs/audio/MEDICIONES_v7.md`.

- **Null tests**: entrada = salida bit a bit en INT16, INT24, 24-en-32 e INT32 cuando no hay procesamiento.
- **Hashes**: xxHash64 canónico contra los vectores de una implementación de referencia independiente.
  - 16 bits en DAC de 24 y float de 24 exacto dan VERIFIED.
  - Un bit cambiado y una URB con error dan MISMATCH.
  - MD5 de STREAMINFO (vector de `hashlib`) en 24, 32 y float.
- **Limitador**: true peak ×16 ≤ −1,61 dBTP (tono, ruido rosa y fs/4 a 45°) con objetivo −1 dBTP.
- **SRC**:
  - THD+N 44,1 → 96 kHz: −214,9 dB; 44,1 → 88,2 kHz: −237,2 dB.
  - Imagen: −214,1 dBc. Banda eliminada (96 → 44,1): ≤ −204,8 dBc.
- **Dither**: armónicos ≤ +0,32 dB sobre el ruido y \|r\| ≤ 0,003. El conformado baja el ruido 12–14 dB en 2–5 kHz.
- **Estrés**:
  - Anillo SPSC: 10⁷ bytes sin pérdidas.
  - Feedback: 10⁶ paquetes sin deriva acumulada.
  - Gapless: 200 troceos aleatorios exactos.
  - DSP: 2,5–3,5 % de tiempo real y 0 asignaciones en `process`.

## 4. DAC probados y quirks

**Ninguno.** No había teléfono (`adb devices` vacío) ni DAC USB en este entorno. Los quirks incluidos (TEAC UD-301,
tomado de ALSA) y el corpus de 6 descriptores son de fuentes públicas, no de pruebas propias.

## 5. Altavoz, cable y Bluetooth en el teléfono de prueba

**No hubo teléfono de prueba**, así que no se pudo leer la frecuencia ni el códec reales. Esto es lo que hace el
código (decisión 91):

- **Altavoz y cable**:
  - Si `getDirectPlaybackSupport` (API 33+) o `isDirectPlaybackSupported` (29–32) confirman salida directa para el
    formato de la fuente, la ruta es «Directo».
  - Si no, el SRC de Ondara (libsoxr VHQ) lleva la señal a la frecuencia del mezclador
    (`PROPERTY_OUTPUT_SAMPLE_RATE`, normalmente 48 kHz). Usa limitador y salida float, así que el SRC de Android no
    actúa.
  - Con la fuente ya a esa frecuencia y sin preamp, no se procesa nada.
- **Bluetooth**: nunca es directo ni bit a bit.
  - Si el dispositivo declara una única frecuencia de enlace, Ondara re-muestrea hacia ella. Si no, no fuerza un
    SRC que Android repetiría.
  - El códec no se puede leer sin permisos de sistema: se muestra «Códec gestionado por el sistema».
  - El botón «Opciones de Bluetooth» explica que el códec y LDAC se eligen en las opciones de desarrollador.
- **DSD por estas salidas**: se convierte a PCM a 88,2 kHz con un filtro de ≥ 100 dB y, si hace falta, pasa por el
  mismo SRC único.

## 6. Presupuesto de tokens

Estimado antes de empezar (método de v5) frente a lo real. Las herramientas no exponen el recuento exacto de
tokens por tarea, así que la columna «real» es cualitativa.

| Tarea | Estimado (entrada / salida) | Real |
|---|---|---|
| driver-nucleo (Codex) | ≈ 3,5 M / 60 k | Codex hizo 6 commits y llegó al límite; Claude terminó |
| dsp-limpio (Codex) | ≈ 3 M / 70 k | Codex hizo 5 commits y llegó al límite; Claude terminó |
| driver-bitperfect (Codex) | ≈ 3 M / 50 k | Codex sin cupo (sin escribir nada); lo hizo Claude entero |
| driver-volumen-hw (Codex) | ≈ 2 M / 35 k | Codex sin cupo; lo hizo Claude |
| salidas-internas (Codex) | ≈ 2 M / 30 k | Codex sin cupo (sin escribir nada); lo hizo Claude |
| ajustes-motor (Codex) | ≈ 2,5 M / 40 k | Hecha por Codex en el segundo intento, cerca de lo estimado |
| Claude (auditoría, revisión, integración) | ≈ 1,5 M / 120 k | Bastante más: asumió 4 de las 6 tareas de código y la medición; la conversación se resumió dos veces por contexto |

Conclusión: el límite de uso de Codex, no la estimación, fue lo que marcó el reparto. Para v8 conviene lanzar las
tareas pesadas de Codex al principio de la ventana de uso y dejar a Claude la integración.

## 7. Riesgos y lo que no se pudo verificar

- Nada está probado con un DAC real: apertura, relojes, feedback en hardware, volumen por Feature Unit, hash
  VERIFIED de extremo a extremo, latencia del cambio de frecuencia ni deriva en ppm.
- usbfs depende del kernel y de SELinux del fabricante; algunos teléfonos pueden negar URB isócronas.
- El controlador propio es la ruta por defecto. Si falla al abrir, vuelve a `AudioTrack` y la ruta lo indica.
- La carga del hilo USB y del DSP en gama baja ARM no está medida (solo en un Ryzen 3 de portátil).
- Sin probar en teléfono: la salida directa de altavoz/cable (`getDirectPlaybackSupport` depende del fabricante),
  la frecuencia real del mezclador, DSD por DoP en un DAC real y el hueco al cambiar de frecuencia.
- Aún no se aplican (la pantalla lo avisa): ReplayGain, URB en vuelo/duración, volumen Software HQ/Fijo y preamp
  digital con el controlador propio, AAudio exclusivo y DSD nativo (se usa DoP).
- Con EQ o efectos activos, altavoz/cable/Bluetooth siguen la ruta de v5 (el EQ en Kotlin, sin el SRC único).
- Quedan dos worktrees de v6 con cambios sin commit (`t3-03c329ba`, `t3-82aff815`) que no son de esta tarea: no se
  han tocado ni borrado.

## 8. Pruebas manuales en el teléfono

1. Conectar el DAC, conceder el permiso USB y abrir «Ruta de la señal». Debe decir «Controlador propio», el
   nombre del DAC, el formato de la fuente y el del DAC, y si es HS o FS.
2. Reproducir un FLAC 24/96. Tras ~5 s debe aparecer «Bit‑perfect verificado» (hash) y, al acabar la pista
   entera, el MD5 de FLAC verificado.
3. Usar las teclas de volumen con el DAC conectado. La barra del sistema mueve el volumen del DAC en dB, la ruta
   sigue siendo bit a bit y al reconectar se arranca en −30 dB o en el último nivel (el menor).
4. Poner un preamp de +6 dB:
   - con ganancia por hardware: se aplica en el DAC y se conserva el bit a bit;
   - si no: aparece el aviso de que se pierde el bit‑perfect y la ruta pasa a «Procesado» con limitador.
5. Desconectar el DAC en plena canción. La app no debe cerrarse y la reproducción debe pausarse, como al quitar
   unos auriculares; no debe seguir sonando por el altavoz. Al pulsar reproducir, suena por la salida del teléfono.
6. Altavoz y auriculares Bluetooth en modo «Procesado HQ». La ruta muestra el SRC de Ondara a la frecuencia de la
   salida, el limitador y el dither, y no debe oírse recorte con un máster caliente.
7. Reproducir un FLAC de 44,1 kHz en un DAC que no admita 44,1. La ruta debe decir «re-muestreado por Ondara ·
   44,1 → 88,2 kHz / 24 bits» y la pista debe terminar completa.
8. Reproducir un álbum gapless (MP3 o AAC con retardo y relleno). No debe haber huecos ni clics entre pistas.
9. Ajustes → Motor de audio con el DAC conectado: el panel «Ruta de la señal» coincide con el del reproductor.
   Cambiar el modo del DAC a «Sistema»: la siguiente pista va por Android y la ruta lo dice. Volver a «Bit-perfect».
10. Reproducir un DSF o DFF: por el DAC, la ruta dice «DoP» y el DAC muestra DSD; por el altavoz, «DSD → PCM
    88,2 kHz» y suena sin ruido. Hacer seek dentro de la pista.
11. En «Avanzado del DAC USB», subir el búfer a 400 ms: la siguiente pista arranca igual y el llenado del búfer
    del diagnóstico sigue estable.

## 9. APK

`app/build/outputs/apk/debug/app-debug.apk`
