# Motor DSP de Ondara

`:core:dsp` procesa PCM intercalado little-endian. Acepta enteros de 16, 24 y 32 bits, 24 en contenedor de 32 y float32. Los bits válidos están alineados a la izquierda. El EQ de Kotlin puede entregar directamente sus muestras de doble precisión a `processDouble`.

| Etapa | Operación | Coste por bloque |
| --- | --- | --- |
| Entrada | Desempaqueta a double. Si toda la ruta PCM es neutra, copia los bytes directamente. | O(n·c) |
| Ganancia | Multiplica por un único factor calculado a partir de preamp + ReplayGain en dB. | O(n·c) |
| SRC | libsoxr 0.1.3, CR64, entrada/salida FLOAT64_I, fase lineal. HIGH usa HQ; VERY_HIGH usa VHQ con precisión de diseño elevada a 32 bits. La banda de paso termina en 0,99 de Nyquist y la eliminada empieza en Nyquist. | O(n·c·t) |
| Volumen | `setVolumeDb` cambia el objetivo con una rampa lineal en amplitud de 10 ms. La ganancia unidad se salta. | O(n·c) |
| Limitador | FIR Blackman polifásico ×4 (32 muestras por fase, una fase cardinal), canales enlazados, deque circular para el mínimo de ganancia. | O(n·c·4·t), deque O(1) amortizado por fotograma |
| Salida | Float32 directo o redondeo al entero más próximo con saturación. TPDF suma dos uniformes centradas de amplitud pico 0,5 LSB con xorshift128+. | O(n·c) o bien O(n·c·t) con shaping |

*n* designa los fotogramas, *c* los canales y *t* las tomas del filtro. El motor fuerza el limitador cuando la ganancia previa supera 0 dB o cuando re-muestrea (los sobrepicos entre muestras de un máster caliente acabarían recortados al cuantizar). El detector aplica un margen entre fases de cos(π/8) al estimar el pico. La ventana de anticipación es de 1,5 ms y la pendiente de ataque permite recorrer toda la escala de ganancia en esa ventana. La liberación exponencial admite 50–200 ms, con 100 ms por defecto. La reducción que lee la UI es la máxima desde el último reset.

El retardo del limitador en fotogramas de salida es `round(outRate × 0,0015) + 16`, incluida la alineación del detector FIR. El SRC añade una cola variable que informa `soxr_delay`. `latencyFrames` suma ambos. El llenado inicial puede producir bloques con cero fotogramas. Al terminar la pista, repetir `drain` con espacio para al menos un fotograma hasta obtener cero. Así se recuperan las colas del SRC y del limitador incluso en pistas más cortas que la latencia. `reset` descarta esas colas y reinicia el estado para otra pista.

AUTO conserva las muestras enteras en una ruta transparente y añade TPDF cuando hay procesamiento o pérdida de precisión. Una entrada double que ya cae en la rejilla de salida también puede atravesar el motor sin dither. TPDF y TPDF_SHAPED lo fuerzan en salidas enteras. OFF redondea. El conformado realimenta el error por canal con el FIR Lipshitz de 5 coeficientes a 44,1 kHz y el Shibata de baja intensidad de 16 coeficientes a 48 kHz. En las demás frecuencias se usa TPDF plano. [Tablas lip44 y shl48 de SoX](https://github.com/chirlu/sox/blob/master/src/dither.c)

## Contrato del hilo de audio

Una instancia de `NativeDspChain` pertenece a un solo hilo. Configurar antes del primer bloque, consultar las métricas y liberar en ese mismo hilo. Una configuración Kotlin fallida conserva la anterior. La configuración y el reset pueden reservar memoria. El procesamiento usa áreas de trabajo preasignadas, sin locks. La variante de libsoxr incluida reserva las FIFO por adelantado y mantiene tablas FFT privadas por plan.

Los dos ByteBuffer deben ser directos y disjuntos, con datos LE entre position y limit. La capacidad de salida requerida es al menos `ceil(frames × outRate / inRate)` fotogramas. La cadena consume el bloque entero y avanza las dos posiciones según los bytes leídos y escritos. El límite de capacidad se comprueba antes del consumo. En C++, una capacidad insuficiente devuelve −1; el envoltorio Kotlin comunica el error con una excepción. La entrada y salida comparten número de canales (1–32); las frecuencias admitidas van de 8 a 768 kHz.

## Compilación y medición

Desde la raíz del repositorio en Linux:

```sh
export PATH="$HOME/Android/Sdk/cmake/3.31.6/bin:$PATH"
cmake -G Ninja -S core/dsp/src/main/cpp -B /tmp/ondara-dsp-host -DCMAKE_BUILD_TYPE=Release
cmake --build /tmp/ondara-dsp-host
ctest --test-dir /tmp/ondara-dsp-host --output-on-failure
/tmp/ondara-dsp-host/dsp_measurements
```

Para compilar las tres bibliotecas JNI de Android API 26:

```sh
for abi in arm64-v8a armeabi-v7a x86_64; do
    build="/tmp/ondara-dsp-$abi"
    cmake -G Ninja -S core/dsp/src/main/cpp -B "$build" \
        -DCMAKE_TOOLCHAIN_FILE="$HOME/Android/Sdk/ndk/30.0.16248370/build/cmake/android.toolchain.cmake" \
        -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-26 -DCMAKE_BUILD_TYPE=Release
    cmake --build "$build"
    readelf -lW "$build/libondara_dsp.so"
done
```

El medidor usa proyección seno/coseno para THD+N, FFT radix-2 con ventana seno¹⁰ para la imagen y reconstrucción Lanczos ×16 para true-peak. Para 96 → 44,1 kHz el residuo más alto entre los siete tonos de banda eliminada medidos fue −204,8 dBc (22 051 Hz). La prueba de dither compara potencia promediada por bin en 512 ventanas coherentes. El control negativo descarta bits bajos de PCM firmado. La carga temporal se mide en el host con bloques estéreo de 1024 fotogramas.

## Licencia

libsoxr se distribuye bajo LGPL-2.1 o posterior. Su biblioteca estática se enlaza dentro de `libondara_dsp.so` con alineación ELF de 16 KiB. Este repositorio GPL-3.0 incluye sus fuentes, modificaciones, avisos y reglas de compilación para reconstruir y reenlazar la biblioteca. Véase [la nota de vendorización](src/main/cpp/third_party/soxr/README.ondara.md).
