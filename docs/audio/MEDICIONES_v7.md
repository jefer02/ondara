# Mediciones v7 — motor de salida de audio

Fecha: 30-11-2026. Rama `feat/v7-motor-audio`.

**Alcance honesto.** Todas las cifras son de **host** (Linux x86-64, AMD Ryzen 3 3250U), con el mismo código C++
que va en las bibliotecas Android, y de tests JVM con dobles. **No había teléfono conectado** (`adb devices` vacío) ni
DAC USB en la mesa: nada de lo de abajo está medido en un dispositivo real. La lista de pruebas manuales en el
dispositivo está en `docs/INFORME_v7.md`.

## 1. Cadena DSP (`:core:dsp`, libsoxr 0.1.3 CR64)

Comando (ver `core/dsp/README.md`):

```sh
cmake -G Ninja -S core/dsp/src/main/cpp -B /tmp/ondara-dsp-host -DCMAKE_BUILD_TYPE=Release
cmake --build /tmp/ondara-dsp-host && ctest --test-dir /tmp/ondara-dsp-host   # 7/7
/tmp/ondara-dsp-host/dsp_measurements
```

| Medición | Valor | Criterio | Estado |
|---|---:|---|---|
| Nulo (entrada → salida sin procesamiento) INT16 / INT24 / 24-en-32 / INT32 | idéntico (bytes y FNV-1a) | bit a bit | OK |
| Preamp +6 dB | 6,000 dB | ± 0,001 dB | OK |
| True peak (×16) tono 1 kHz con limitador a −1 dBTP | −1,69 dBTP | ≤ −1 dBTP | OK |
| True peak (×16) ruido rosa | −1,61 dBTP | ≤ −1 dBTP | OK |
| True peak (×16) fs/4 a 45° (peor caso entre muestras) | −1,69 dBTP | ≤ −1 dBTP | OK |
| THD+N 44,1 → 96 kHz | −214,9 dB | < −140 dB | OK |
| THD+N 44,1 → 88,2 kHz | −237,2 dB | < −140 dB | OK |
| Imagen 22,05–48 kHz (44,1 → 96) | −214,1 dBc | < −150 dBc | OK |
| Banda eliminada 96 → 44,1 (7 tonos, 22 051–47 000 Hz), peor | −204,8 dBc | ≤ −175 dBc | OK |
| Dither TPDF: armónicos 2–5 sobre la mediana vecina (44,1 / 48 kHz) | +0,27 / +0,32 dB | ≤ +3 dB | OK |
| Dither TPDF: correlación error/señal (44,1 / 48 kHz) | 0,0014 / 0,0030 | \|r\| < 0,01 | OK |
| Conformado de ruido 2–5 kHz frente a TPDF plano (Lipshitz 44,1 / Shibata 48) | −14,2 / −12,0 dB | < 0 dB | OK |
| Control negativo (truncar sin dither) | +261,8 dB de armónicos | > +3 dB (el medidor detecta la distorsión) | OK |
| Tiempo de proceso / tiempo real (bloques estéreo de 1024) | 2,5–3,5 % | < 20 % en este host | OK |
| Asignaciones en `process` desde el primer bloque | 0 | 0 | OK |

Notas:
- THD+N e imagen se miden en double antes de cuantizar: reflejan el SRC, no el formato de salida.
- El limitador se activa siempre que hay ganancia positiva **o re-muestreo** (corrección de la revisión: sin ella,
  los sobrepicos entre muestras de un máster caliente se recortaban al cuantizar).

## 2. Controlador USB (`:core:usbdriver`)

`ctest` host (2/2):
- `iso_packetizer_test`: realimentación anclada al nominal sin deriva acumulada en 10⁶ paquetes; estrés SPSC de 10⁷
  bytes sin pérdidas ni duplicados.
- `canonical_pcm_hash_test`: xxHash64 canónico contra vectores de una implementación de referencia independiente
  (vacío `0xef46db3751d8e999`); puntos de control partidos dentro de bloques en 8 posiciones; punto de control pedido
  en la posición actual con el anillo vacío.

## 3. Verificación bit-perfect (tests JVM, `playback`)

| Prueba | Resultado |
|---|---|
| 16 bits en DAC de 24 (forma canónica) | VERIFIED |
| Float de 24 bits exacto en 32 bits | VERIFIED |
| Un bit cambiado en el camino | MISMATCH (definitivo) |
| URB con error (hueco sin hashear) | MISMATCH al sonar el punto de control |
| Punto de control final pedido con el anillo vacío | VERIFIED (no un falso MISMATCH) |
| Sink de extremo a extremo con endpoint USB simulado (`HashingIsoStream`) | VERIFIED; con un bit cambiado, MISMATCH y `bitPerfect = false` |
| MD5 de STREAMINFO (vector calculado aparte con `hashlib`): 24 empaquetado, 32 y float | VERIFIED; una muestra distinta, MISMATCH; pista empezada a mitad, sin veredicto |

## 4. Gapless y re-muestreo en el controlador propio (tests JVM)

- `GaplessTrim`: 200 casos aleatorios (troceo y aceptación parcial del anillo al azar) → la salida es exactamente
  `[retardo, total − relleno)`, sin pérdidas ni duplicados. Caso MP3 típico (1105 + 1152) exacto.
- Pistas consecutivas con el mismo formato: la sesión USB sigue sin vaciarse ni cerrarse; una discontinuidad real
  (> 200 ms) vacía y reancla.
- DAC sin la frecuencia de la fuente: abre a la mejor de la misma familia (44,1 → 88,2 kHz), la posición sigue en
  fotogramas de la fuente y la pista no termina hasta que suenan las colas del SRC.

## 5. DSD → PCM (`:core:dsp`, `dsd_measurements`, 4 ctest)

Entrada: modulador sigma-delta de 2.º orden a 2,8224 MHz empaquetado en DoP v1.1 estéreo; salida float a 88,2 kHz.

| Medición | Valor | Criterio | Estado |
|---|---:|---|---|
| 1 kHz a −6 dBFS (DSD64): error de ganancia | 0,00 dB | < 0,05 dB | OK |
| 1 kHz a −6 dBFS (DSD128) | 0,00 dB | < 0,05 dB | OK |
| Rechazo de un tono a 24 / 30 / 40 kHz | −100,9 / −115,4 / −137,3 dB | ≤ −100 dB | OK |
| Patrón de silencio DSD 0x69 (RMS) | −335,5 dBFS | < −100 dBFS | OK |

Extractor DSF/DFF y empaquetado DoP: 5 tests JVM con archivos sintéticos (marcadores alternos, orden de bits de
DSF, desentrelazado de DFF, rechazo de DST, búsqueda por unidad).

## 6. Salidas internas y controlador propio (tests JVM)

- `InternalOutputs` (9): directo solo con confirmación del sistema, SRC propio a la frecuencia del mezclador,
  bypass real con todo neutro, Bluetooth nunca directo ni bit a bit, sin SRC hacia un enlace desconocido.
- `CleanDspStage` (3): 60 casos de troceo y aceptación parcial aleatorios con colas del SRC y recorte gapless exactos;
  marcas de tiempo continuas a la frecuencia de salida; seek sin recorte inicial.
- Reajuste del DAC (3): seek con la misma sesión, cambio de frecuencia sin liberar el USB, fallo → una liberación.

## 7. Pendiente de medir en dispositivo

Ver la lista de pruebas manuales de `docs/INFORME_v7.md`: hash VERIFIED con un DAC real, deriva del reloj (ppm) y
carga del hilo USB, latencia de cambio de frecuencia, salida directa/AAudio en altavoz y cable.
