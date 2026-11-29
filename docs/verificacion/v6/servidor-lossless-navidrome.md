# Verificación: streaming Lossless desde Navidrome (2026-11-29)

Servidor: Navidrome 0.64.2 (binario oficial de GitHub) en `127.0.0.1:4533`, con ffmpeg del sistema para transcodificar.
Biblioteca de prueba generada con ffmpeg:

| Archivo | Bits | Frecuencia | MD5 de audio (STREAMINFO) |
|---|---|---|---|
| `01 Sonata HiRes.flac` | 24 | 96 000 Hz | 208d4052c88f4136f6fa4d39dabdc673 |
| `02 Balada CD.flac` | 16 | 44 100 Hz | 131bfae8d3c028108821d4fd0436d60b |

Prueba: `LiveSubsonicTest` (`source/servers`, opt-in con `ONDARA_LIVE_SUBSONIC_*`), con el `SubsonicProvider`
de producción y autenticación por token + sal:

```
Conexión: Navidrome 1.16.1
Lossless: 716908 bytes, idéntico al original, 24 bits / 96000 Hz
Medium: OggS 136116 bytes (transcodificado por el servidor)
```

- "Lossless" (`format=raw`) devuelve el archivo **byte a byte idéntico** al original (SHA-256 igual): sin
  transcodificación, 24 bits / 96 kHz conservados en el flujo recibido.
- La insignia calculada con lo declarado por el servidor es "Hi-Res 24/96".
- "Medium" llega como Ogg (Opus 160 kbps) y no lleva insignia.

Pendiente de verificar en un teléfono: la decodificación por Media3 y la salida (no hay `adb devices`).
