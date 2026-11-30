# Motor isócrono USB

`UsbDriverModule` aporta `IsoStreamFactory` al componente Hilt de la aplicación. Quien abre el DAC debe configurar
su reloj o frecuencia, reclamar la interfaz y activar el *alt setting* antes de llamar a `start`. Debe usar
`maxPacketBytes` efectivo, incluidas las transacciones adicionales en high-speed. La conexión queda reservada para
este flujo mientras esté activo. Las operaciones asíncronas de `UsbRequest` y las URB del motor compartirían la
misma cola usbfs. Al terminar, llamar a `IsoStream.close()` antes de soltar la interfaz y cerrar la conexión.

El motor duplica el descriptor de USB para trabajar sobre la misma sesión usbfs, conserva el descriptor original
y encola ocho URB por endpoint por defecto, con unos 2 ms de paquetes por URB. `NativeIsoStream` admite profundidades
de 2 a 16 URB y duraciones de 1 a 16 ms. Los paquetes de OUT salen de un búfer SPSC del tamaño de `bufferMs`.
El hilo ISO completa los paquetes con ceros durante una pausa o falta de PCM. `flush()` descarta el PCM pendiente
y reinicia la posición. Las URB ya encoladas todavía pueden llegar al DAC hasta agotar la cola, pero sus fotogramas
no se suman a la nueva posición.

La realimentación explícita acepta 3 bytes en 10.14 y 4 bytes en 16.16. En high-speed convierte la medida por
microtrama a fotogramas por paquete OUT. El filtro usa ±1 % del último ritmo aceptado, igual que el empaquetador JVM,
y descarta ritmos que harían exceder el tamaño máximo del endpoint.

## Tiempo real (v7)

- **Sin locks en el hilo USB.** Pausa, reanudar y flush se publican con un número de secuencia atómico
  (`requested_`); el hilo USB lo aplica en `applyControl`, guarda `acknowledged_` y escribe en un `eventfd` de
  confirmación. El llamador (serializado por `NativeIsoStream`) espera en ese `eventfd`. En el hilo USB solo hay
  cargas/almacenamientos atómicos, `ioctl` de usbfs, `poll` y `write` a `eventfd`: ni `malloc`, ni mutex, ni logs,
  ni JNI.
- **Prioridad y ADPF.** `SCHED_FIFO` si el sistema lo permite, si no `nice -19`. Con API 33+ se crea una sesión
  `APerformanceHint` (cargada con `dlopen`, minSdk 26) con objetivo = duración de una URB. Como ADPF puede entrar
  en Binder, el hilo USB solo deja la duración medida en una cola SPSC fija y un hilo auxiliar la reporta.
- **Feedback anclado al nominal.** Se aceptan solo lecturas dentro de ±1 % del ritmo **nominal** (antes, del
  último aceptado, que podía derivar) y por debajo del máximo del endpoint, con una media exponencial de peso 1/8.
  El acumulador fraccional conserva su fase. Se publican la desviación en ppm y los rechazos.
- **Medidas** (`IsoStreamStats`): underruns por paquete, errores de URB, bytes en el búfer y capacidad, ppm,
  rechazos de feedback, carga del hilo (tiempo ocupado / tiempo de pared en ventanas de 1 s), hash y fotogramas
  hasheados.
- **Hash bit-perfect (diagnóstico).** Con `hashValidBits > 0`, el hilo USB calcula un xxHash64 en streaming de las
  muestras **que realmente salieron** en URB completadas sin error, nunca de los ceros de una pausa o underrun.
  Forma canónica: cada muestra como `int32` little endian con signo, alineada a la derecha a `validBits`, así que
  no depende del contenedor (16 bits en ranura de 24/32 da el mismo hash que la fuente). `CanonicalPcmHash.kt`
  implementa lo mismo en Kotlin para el lado decodificado; el vector de prueba está verificado contra una
  implementación de referencia de XXH64. Una URB con error sigue contando para la posición, pero no entra en el
  hash: el resultado será `MISMATCH`, que es lo honesto.

Complejidad: empaquetado y copia O(n) por paquete (n muestras), búfer circular O(1) por operación (más la copia),
hash O(n) bytes, parseo de descriptores O(d).

## Compilar y probar

Desde la raíz del repositorio, para compilar el AAR, validar la integración Hilt en la aplicación y ejecutar
los tests JVM y Detekt.

```sh
./gradlew :app:assembleDebug :core:usbdriver:assembleDebug :core:usbdriver:testDebugUnitTest :core:usbdriver:detekt
```

En Linux, con CMake y el compilador C++ del sistema.

```sh
cmake -S core/usbdriver/src/main/cpp -B /tmp/ondara-usbdriver-host -DCMAKE_BUILD_TYPE=Release
cmake --build /tmp/ondara-usbdriver-host
ctest --test-dir /tmp/ondara-usbdriver-host --output-on-failure
```

Para compilar solo el código nativo Android con las herramientas del SDK.

```sh
usb_cmake="$HOME/Android/Sdk/cmake/3.31.6/bin"
usb_ndk="$HOME/Android/Sdk/ndk/30.0.16248370"
for usb_abi in arm64-v8a armeabi-v7a x86_64; do
    usb_build="/tmp/ondara-usbdriver-$usb_abi"
    "$usb_cmake/cmake" -S core/usbdriver/src/main/cpp -B "$usb_build" -G Ninja \
        -DCMAKE_MAKE_PROGRAM="$usb_cmake/ninja" -DCMAKE_TOOLCHAIN_FILE="$usb_ndk/build/cmake/android.toolchain.cmake" \
        -DANDROID_ABI="$usb_abi" -DANDROID_PLATFORM=android-26 -DCMAKE_BUILD_TYPE=Release
    "$usb_cmake/cmake" --build "$usb_build"
    readelf -lW "$usb_build/libondara_usbdriver.so"
done
```

## Compatibilidad

- La política SELinux o el kernel del fabricante pueden impedir operaciones usbfs aunque Android conceda acceso
  al DAC. `start()` devuelve `false` si falla la carga o Linux rechaza las primeras URB. Una desconexión o errores
  persistentes durante la reproducción se exponen mediante `isFailed()`.
- Las salidas asíncronas con realimentación implícita usan el ritmo nominal, que puede derivar frente al reloj del
  DAC. La compatibilidad con esos DAC requiere seguir el endpoint isócrono que hace de referencia.
- La planificación sigue el modelo de `IsoPacketizer`, con `bInterval=1` en full-speed y `1..4` en high-speed.
  Un *alt setting* con intervalos distintos se rechaza para evitar una cadencia errónea.
