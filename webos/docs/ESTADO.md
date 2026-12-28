# Ondara TV para LG · estado de cada función

Etiquetas (regla 10 del encargo):

- **Probada en simulador**: pasa las pruebas automáticas en los simuladores oficiales de LG webOS TV 22, 23, 24, 25
  y 26 (`scripts/sim/*.mjs`, resultados y capturas en `docs/capturas/`).
- **Probada en Node real**: el código del servicio se ejecutó con los binarios oficiales de Node de cada webOS
  (12.21.0, 16.19.1, 20.12.2).
- **Pendiente en TV real**: todavía no se ha probado en un televisor LG. **Nada de esta lista está demostrado en un
  LG de verdad.**

Los simuladores son Electron: su motor dice ser el de cada webOS (Chrome/87…132 y sin `Array.prototype.at` en el de
22), pero no tienen el reproductor, los códecs, la memoria ni la CPU de un televisor. Los tirones medidos en ellos
varían de 0 % a 90 % según si su ventana está al frente (Electron limita los fotogramas): **no son medidas de
rendimiento**.

## Fase 1 · Base (cerrada el 2026-12-28)

| Función | Estado |
|---|---|
| Paquete `.ipk` con `ares-package` (app `app.ondara.lg`, 18 KB de JS comprimido) | Probada en simulador · pendiente en TV real (instalación) |
| Aviso claro en webOS anterior a 22 (Chromium < 87) en lugar de pantalla en blanco | Probada en simulador (motor forzado a Chromium 68) |
| Bienvenida del primer inicio con prueba de animación de 2,4 s | Probada en simulador |
| Niveles Alto/Medio/Bajo: empieza en Medio, baja con > 8 % de tirones, sube con < 2 % (Alto solo webOS 24+) | Lógica con pruebas unitarias · probada en simulador · **pendiente en TV real** (los tirones reales) |
| Ajustes › Efectos visuales: Automático, Alto, Medio, Bajo | Probada en simulador |
| Barra lateral como Android TV (Inicio, Buscar, Videos, Biblioteca, Ajustes; «Reproduciendo» con cola) | Probada en simulador |
| Un único foco visible siempre; recuperación si desaparece | Probada en simulador (también tras 66 pulsaciones seguidas y al volver a pintar) |
| Memoria del foco al volver a una pantalla | Probada en simulador |
| Mando normal: flechas, OK, Atrás (461) | Probada en simulador (teclas inyectadas por CDP) · pendiente en TV real |
| Teclas multimedia 415, 19, 413, 412, 417 | Traducción con pruebas unitarias; sin uso hasta el reproductor (fase 3) |
| Magic Remote: pasar el puntero mueve el foco; una flecha sigue desde ahí; rueda = arriba/abajo | Probada en simulador (ratón por CDP) · **pendiente en TV real** (puntero y rueda de verdad) |
| Movimientos de puntero «falsos» (DOM que cambia bajo un cursor quieto) no roban el foco | Probada en simulador |
| Atrás: contenido → barra → Inicio → `platformBack()` (webOS 6+ pregunta si salir) | Probada en simulador (llamada interceptada) · pendiente en TV real (el diálogo del sistema) |
| Con música, «¿Salir de Ondara?» propio que avisa de que la música se detendrá | Probada en simulador |
| Diálogos que atrapan el foco y lo devuelven al cerrarse | Probada en simulador |
| Filas virtualizadas (8 × 200 elementos con ~65 celdas en el DOM; montón JS 10–15 MB) | Probada en simulador · pendiente en TV real (memoria) |
| Diseño a 1920 × 1080 (las capturas del simulador salen a 1280 × 720, como se ve en un panel HD) | Probada en simulador |
| Colores, tamaños, tiempos e iconos generados desde el tema y el código Android | `scripts/gen-theme.mjs`, `scripts/gen-icons.mjs` |

Inicio, Buscar, Videos, Biblioteca y Reproduciendo muestran «llega en la próxima versión» con una acción real
(«Ir a Ajustes»): se completan en las fases 3 y 4.

## Pruebas

```bash
cd webos
npm test                              # lógica de la app, vectores de Connect y aislamiento (Node del PC)
npm run typecheck
node scripts/build.mjs --dev && node scripts/sim/fase1.mjs   # simuladores 22–26 (en ~/webos-simuladores)
node scripts/build.mjs --package      # dist/Ondara-TV-LG-<versión>.ipk
```
