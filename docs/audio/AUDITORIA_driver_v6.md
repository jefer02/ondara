# Auditoría del driver USB de v6 (base de v7)

Fecha: 2026-11-30 · Rama auditada: `feat/v6-ligero-audio-local` @ `ecf74e8` · Autor: Claude Code.

Alcance: `core/usbaudio` (JVM: parser, empaquetador, DoP), `core/usbdriver` (C++: motor isócrono usbfs) y
`playback/.../audio/UsbDirect*.kt` (apertura del DAC, relojes, Feature Unit, sink Media3).

Leyenda: **Cumple** · **Parcial** · **No cumple**. Rutas relativas a la raíz del repositorio.

## Decisión de base: usbfs directo, no libusb

El prompt propone `libusb` + `libusb_wrap_sys_device`. En Android sin root, libusb termina haciendo exactamente lo
mismo que el motor de v6: `ioctl(USBDEVFS_SUBMITURB / REAPURBNDELAY / DISCARDURB)` sobre el descriptor que entrega
`UsbDeviceConnection.getFileDescriptor()`. El motor de v6 ya hace eso en ~400 líneas auditables
(`core/usbdriver/src/main/cpp/iso_stream.cpp`), sin hilos auxiliares de libusb, sin su planificador de eventos y sin
asignaciones en la ruta caliente. Cambiarlo por libusb añadiría ~25 000 líneas LGPL, un segundo hilo de eventos y el
mismo techo de compatibilidad (SELinux/kernel del fabricante). **Se conserva usbfs**; libusb no se incluye y por eso
no figura en los créditos como dependencia (se menciona como alternativa evaluada).

## 1. Descriptores

| Punto | Estado | Dónde | Nota |
|---|---|---|---|
| UAC1 y UAC2, interfaces alternas AS | Cumple | `core/usbaudio/.../UacDescriptors.kt:101-121` | Alt 0 sin endpoints se ignora, alt > 0 se construye. |
| UAC3 (modo compatible) | No cumple | `UacDescriptors.kt:108-112` | Protocolo 0x30 se descarta. Los DAC UAC3 exponen una configuración UAC1/UAC2 de compatibilidad (BADD); hay que elegirla. |
| PCM 16/24/32, `bSubslotSize` y `bBitResolution` | Cumple | `UacDescriptors.kt:276-289, 336` | Valida `bitResolution ≤ subslot·8`. |
| Endpoint asíncrono / adaptativo / síncrono | Cumple | `UacDescriptors.kt:305-326` | `SyncType` y uso (datos / feedback / implícito). |
| Feature Units | Parcial | `UacDescriptors.kt:191-212` | Se guardan los bitmaps crudos por canal; la interpretación de Volume/Mute está en `UsbDirectControls.kt:95-106`. No hay modelo en dB. |
| Clock Sources / Selectors | Cumple | `UacDescriptors.kt:169-189` | |
| Tolerante a descriptores mal formados | Cumple | `UacDescriptors.kt:53-60` y comprobaciones de longitud | Test `descriptor truncado no rompe` (`UsbAudioTest.kt:90`). Falta un corpus de descriptores reales grabados. |
| Formato RAW (DSD nativo) | Parcial | `UacDescriptors.kt:269` | Se detecta el bit 31 pero nunca se usa. |

## 2. Relojes

| Punto | Estado | Dónde | Nota |
|---|---|---|---|
| UAC2 `SET_CUR` de `CS_SAM_FREQ_CONTROL` consultando `RANGE` | Cumple | `playback/.../UsbDirectControls.kt:49-59` | |
| Selección de Clock Selector | Parcial | `UsbDirectControls.kt:62-72` | Solo **sigue** el selector activo; no lo cambia si el reloj activo no admite la frecuencia. |
| UAC1: frecuencia en el endpoint | Cumple | `UsbDirectControls.kt:41-47` | |
| Lectura y verificación tras configurar | Parcial | `UsbDirectControls.kt:58` | UAC2 sí (`GET_CUR == rate`); UAC1 no relee (`GET_CUR` del endpoint). Sin pausa configurable tras el cambio (quirks). |

## 3. Transferencias isócronas

| Punto | Estado | Dónde | Nota |
|---|---|---|---|
| Feedback 10.14 (FS) y 16.16 (HS) | Cumple | `core/usbdriver/src/main/cpp/iso_packetizer.h:39-44`, `iso_stream.cpp:314-322` | Prueba 4 bytes y cae a 3 en FS (`iso_stream.cpp:189-194`). |
| Acumulador fraccional sin deriva | Cumple | `iso_packetizer.h:20-25` | Racional exacto 16.16; 44/45 a 44,1 kHz. |
| **Ventana del feedback** | **No cumple** | `iso_packetizer.h:27-37` | El ±1 % se compara con el **último ritmo aceptado**, no con el nominal: una serie de lecturas sesgadas puede desplazar el ritmo sin límite (paseo aleatorio). Debe acotarse respecto al nominal. |
| Desviación en ppm registrada | No cumple | `iso_stream.h:30-34` | Solo se guarda `feedbackRate16`; ni ppm ni media. |
| Realimentación implícita | No cumple | `core/usbdriver/README.md` (Compatibilidad) | Usa ritmo nominal; deriva en esos DAC. |
| Adaptativo / síncrono con acumulador | Cumple | `iso_packetizer.h` | |
| Varias transferencias en vuelo | Cumple | `iso_stream.cpp:72-118` | 2–16 URB de 1–16 ms (por defecto 8 × 2 ms). |
| `bInterval` y microframes HS | Parcial | `iso_stream.cpp:75`, `UsbDirectPcm.kt:55-56` | Acepta 1..4; otros intervalos se rechazan en lugar de soportarse. |

## 4. Búferes y tiempo real

| Punto | Estado | Dónde | Nota |
|---|---|---|---|
| Búfer SPSC lock-free | Cumple | `core/usbdriver/src/main/cpp/pcm_ring.h` | O(1) por operación (+ memcpy O(n)). Capacidad no potencia de 2 (usa doble vuelta, correcto). |
| Tamaño configurable, indicador de nivel | Parcial | `iso_stream.cpp:89-91`, `iso_stream.h:43` | `bufferMs` configurable; `bufferedBytes()` existe pero no se publica a la UI. |
| Hilo USB sin asignaciones | Cumple | `iso_stream.cpp:221-239` | Todo reservado en `prepare`. |
| Hilo USB sin locks | Parcial | `iso_stream.cpp:380-395` | Toma un mutex **solo** cuando hay un comando pendiente (pausa/flush). Aceptable pero no es estrictamente lock-free. |
| Prioridad de audio | Parcial | `iso_stream.cpp:31-38` | Intenta `SCHED_FIFO` y cae a `nice -19`. Sin ADPF (`APerformanceHint`). |
| Underrun → ceros, contado | Cumple | `iso_stream.cpp:230-238` | Nunca repite muestras. Cuenta por paquete. |

## 5. Ciclo de vida

| Punto | Estado | Dónde | Nota |
|---|---|---|---|
| Desconexión en caliente sin crash | Cumple | `iso_stream.cpp:163-166, 308-310`; `UsbDirectAudioSink.kt:160-166` | Pasa a la salida de Android (`fail` → sink de respaldo). No hay ajuste "pausar en vez de cambiar de salida". |
| Reconexión automática | Parcial | `AudioRouteMonitorImpl.kt` | Se vuelve a abrir en la siguiente `configure` de Media3; no hay reanudación explícita. |
| Liberación de la interfaz | Cumple | `UsbDirectOutput.kt:152-156, 186-184` | Alt 0, release y close en todos los caminos. |
| Aviso de exclusividad | Cumple | `feature/settings/.../UsbDacNotice.kt` | |

## 6. Compatibilidad

| Punto | Estado | Dónde | Nota |
|---|---|---|---|
| Quirks por VID:PID en JSON | No cumple | — | No existen. |

## 7. Bit-perfect (sección 3.2)

| Punto | Estado | Dónde | Nota |
|---|---|---|---|
| Alt con frecuencia exacta y profundidad ≥ fuente | Cumple | `UsbDirectPcm.kt:41-52`, `UacDescriptors.kt:409-412` | Nunca trunca. |
| 16 en ranura 24/32 con ceros | Cumple | `UsbDirectPcm.kt:101-105` | |
| Float exacto → bit a bit; si no, TPDF | Cumple | `UsbDirectPcm.kt:90-100` | Usa `Random.Default` por muestra (lento, pero correcto). |
| SRC si el DAC no admite la frecuencia | No cumple | `UsbDirectAudioSink.kt:75` | Se rechaza y se vuelve a Android (que re-muestrea con su SRC). |
| Cambio de frecuencia entre pistas | Parcial | `UsbDirectAudioSink.kt:87-92, 253-264` | Cada `flush`/`configure` **cierra y reabre** el DAC (reloj nuevo). Sin pausa por quirk, sin "frecuencia fija". |
| Gapless | Parcial | `UsbDirectAudioSink.kt:79-85` | Pistas con `encoderDelay/Padding` se derivan a Media3. Las demás sí son continuas. |
| Sin procesamiento en bit-perfect | Cumple | `PlayerFactory.kt:322`, decisión 78 | Pausa = ceros del motor (`iso_stream.cpp:230`). |
| DoP | Parcial | `core/usbaudio/.../IsoPacketizer.kt:81-99` | Solo el empaquetador JVM y su test; no hay ruta DSF/DFF → DoP. |
| DSD nativo | No cumple | — | |
| Verificación por hash | No cumple | `UsbDirectAudioSink.kt:197-198` | "Bit a bit" se **deduce** del formato; nunca se mide. |
| MD5 de STREAMINFO | No cumple | — | |

## 8. Volumen (sección 3.3)

| Punto | Estado | Dónde | Nota |
|---|---|---|---|
| Volume/Mute del Feature Unit con RANGE | Parcial | `UsbDirectControls.kt:74-136` | Funciona, pero en **fracción lineal de unidades** (0..1), no en dB; un paso de 5 % cerca del mínimo son decenas de dB. |
| Teclas del teléfono → DAC | Parcial | `app/.../MainActivity.kt:312-319` | Solo con la app en primer plano (`onKeyDown`); la barra del sistema no muestra el volumen del DAC. |
| Volumen recordado por DAC y arranque seguro | No cumple | — | |
| Preamp por hardware | No cumple | — | |

## Conclusión: qué se conserva y qué se reescribe

**Se conserva** (con retoques): el motor usbfs (`iso_stream.cpp`, `pcm_ring.h`), el parser UAC1/UAC2, la apertura
del DAC y la liberación (`UsbDirectOutput.kt`), el reempaquetado bit a bit (`UsbDirectPcm.kt`) y el sink Media3.

**Se corrige o amplía**:
1. Ventana del feedback anclada al ritmo **nominal** (±1 000 ppm) + media móvil y ppm publicados.
2. ADPF (`APerformanceHint`, API 33+, cargado con `dlsym`) y prioridad de audio.
3. Nivel del búfer y estadísticas completas (ppm, nivel, underruns, errores) hacia la UI.
4. UAC3 → configuración de compatibilidad; quirks JSON por VID:PID (pausa tras cambio de reloj, feedback forzado
   a 3 bytes, ignorar volumen, frecuencias falsas).
5. Hash xxHash64 en el motor de **lo que realmente sale por USB** (sin relleno) frente al de las muestras decodificadas.
6. Volumen en dB (1/256 dB), curva perceptual, recuerdo por DAC, arranque seguro, teclas vía `MediaSession`.

**Se escribe nuevo**: motor DSP de 64 bits (preamp, limitador true-peak ×4, dither TPDF + noise shaping, SRC),
política de rutas por salida, `SignalPathReport` y la pantalla «Motor de audio».
