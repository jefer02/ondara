# Reproducción y red

## Punto de partida

Base `42a10dc` (0.3.18). En debug, `PerfLog` relaciona el toque con `inicio_resolucion`, `sondeo_inicio`, `sondeo_fin`,
`candidato_elegido`, `primer_byte_audio`, `primer_buffer`, `STATE_READY` y `primer_audio`. Esta última marca sigue el reloj de audio.
No había dispositivo en `adb devices` ni trazas físicas disponibles.

Antes de editar, `StartupLatencyTest` dio 190 ms en el escenario Wi-Fi y 1.000 ms en móvil limitado con reloj virtual.
Los rangos inicial y final **ya se solapaban**. En esa simulación el sondeo aportaba 30 y 180 ms respectivamente.
Los 220 y 1.180 ms del control secuencial son una comparación sintética. Ninguna de esas cifras mide la nueva versión en un teléfono.

## Cambios

- La validación sigue comprobando el inicio y, si se conoce la longitud, el último byte. El prefijo íntegro de hasta 4 KiB
  se publica después de validar ambos rangos. Antes se descartaba y la reproducción volvía a pedirlo.
  El resolvedor comparte llamadas simultáneas, también cuando fallan. Al salir el último consumidor cancela la extracción y los sondeos.
- La clave de disco incluye proveedor, id, calidad, itag, MIME, tasa y longitud. La firma temporal puede rotar.
  El cliente OkHttp compartido conserva su pool. NewPipe sigue siendo el único extractor de YouTube.
  Si falta la pista de audio, se admite el progresivo del mismo id. No se busca otra grabación por título.
- El medidor de Media3 y las lecturas HTTP del audio aportan caudal y tiempo hasta el primer byte. Media exponencial con peso 1/3
  para la nueva muestra, dos observaciones para bajar y tres para subir. Se reinicia al cambiar de red.
  No hay pruebas activas de velocidad.
- Automático es opcional e independiente para Wi-Fi y datos. Dos booleanos al final de `UserSettings` valen `false` por defecto.
  Se mantienen las preferencias fijas para descargas, servidores, extensión configurada, DAC USB y rutas limpias.
  Los documentos y las descargas completas se abren antes de resolver. La variante queda fijada al abrir el flujo.

| Perfil | Condición | Automático | Arranque / reanudación | Reserva mín. / máx. | Precarga explícita |
|---|---|---|---|---|---|
| OFFLINE | Sin red activa | — | 600 / 2.000 ms | 15 / 50 s | Ninguna |
| VERY_SLOW | <160 kbit/s o ≥1.500 ms al primer byte | LOW | 1.200 / 4.500 ms | 30 / 75 s | Metadatos de la siguiente |
| SLOW | <512 kbit/s o ≥700 ms | NORMAL | 850 / 3.000 ms | 25 / 60 s | Siguiente, 48 KiB |
| NORMAL | Resto o sin muestras | HIGH | 600 / 2.000 ms | 15 / 50 s | Dos siguientes y anterior, 256 KiB por pista |
| FAST | ≥3 Mbit/s y ≤250 ms | HIGH | 400 / 1.800 ms | 15 / 50 s | Igual que NORMAL |
| UNSTABLE | Dos errores en 30 s | LOW | 1.200 / 4.500 ms | 30 / 75 s | Metadatos de la siguiente |

En red medida el máximo baja a una pista y 96 KiB. Con ahorro de datos se piden solo metadatos y Automático se limita
a NORMAL o LOW. Se consulta el orden de Media3, también al mezclar o ampliar Flow. Se cancela el plan obsoleto
y se omiten locales y descargas completas. Media3 conserva su límite de memoria.

## Recuperación y verificación

403/410 permiten renovar la URL. Los reintentos de reproducción mantienen el id y el formato. Media3 conserva posición y pausa.
Para 429, 5xx, DNS y timeout hay hasta tres reintentos por carga, con base de 500, 1.000 y 2.000 ms más un aleatorio de hasta
el 50 %. `Retry-After` en segundos o fecha HTTP fija el mínimo. Si excede 60 s, se abandona el reintento inmediato.
Las descargas conservan sus fragmentos y el límite externo de WorkManager.

Pendiente en dispositivo con red controlada, comparar mediana y p95 de toque a primer audio en frío, con prefijo y con caché,
contar cortes y verificar cambios de Wi-Fi a datos, pausas durante renovación, servidores, Hi-Res, salida bit-perfect y DAC USB.
