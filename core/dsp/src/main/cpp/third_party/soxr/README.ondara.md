libsoxr 0.1.3, archivo original de SourceForge redistribuido por Debian:
https://deb.debian.org/debian/pool/main/libs/libsoxr/libsoxr_0.1.3.orig.tar.xz

Se conservan las dependencias C del motor CR64 y FFT4g según el grafo de compilación de Ninja.
Se excluyen herramientas, pruebas, bindings, motores float, SIMD y velocidad variable.
soxr-config.h procede de configure_file del CMake original sobre Linux little-endian,
con CR64 activo y CR32/S, CR64S, AVFFT, PFFFT y OpenMP desactivados. Se desactivaron
explícitamente VR32 y DEV_TRACE en la cabecera generada.
Cambios de Ondara: fft4g64.c reserva tablas por plan para evitar la caché global en audio;
fifo.h reserva 1 MiB por FIFO al crear las etapas. Licencias en LICENCE y COPYING.LGPL.
