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
