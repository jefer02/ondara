# Ondara TV para LG (webOS)

App web empaquetada como `.ipk` para televisores LG. Proyecto independiente de Gradle: todo se hace con `npm`.
No reutiliza Compose, Media3 ni NewPipe; sí el diseño (`core/designsystem/.../themes/ondara.json`), los textos y el
protocolo de conexión con el teléfono (`docs/connect/PROTOCOLO.md`).

**Estado: fase 1 cerrada** (base: paquete, diseño, foco, mando y Magic Remote). Qué está probado y dónde:
[docs/ESTADO.md](docs/ESTADO.md). Nada está probado todavía en un televisor LG real.
Fase 0 (pruebas técnicas en el PC): [docs/FASE0.md](docs/FASE0.md).

```
webos/
  app/        interfaz (TypeScript + Preact): app/src/{focus,platform,perf,state,ui,screens,theme}
  fase0/      app de pruebas de la fase 0; se convierte en Ajustes › Diagnóstico en la fase 6
  service/    código común del servicio JS de webOS (Node 12.21+): youtubei.js adaptado y polyfills
  shared/     protocolo y criptografía de Ondara Connect (compartido por app y servicio)
  tests/      pruebas (node --test) y pruebas de compatibilidad con el Node de cada webOS (tests/compat)
  scripts/    compilación, empaquetado (ares-package) y utilidades del PC
  docs/       informes y guías
```

| Comando | Qué hace |
|---|---|
| `npm run build` / `build:dev` | Compila la app en `dist/app` (dev: mapas de código y laboratorio de foco `#lab`) |
| `npm run package` | `dist/Ondara-TV-LG-<versión>.ipk` con `ares-package` |
| `npm run sim:fase1` | Pruebas en los simuladores oficiales 22–26 (`WEBOS_SIM_DIR`, por defecto `~/webos-simuladores`) |
| `npm test` | Pruebas. Con `NODE_COMPAT=ruta/node12:ruta/node16` también en esos binarios |
| `npm run typecheck` | TypeScript estricto sin emitir |
| `npm run fase0:package` | Compila y genera `dist/Ondara-TV-LG-fase0-<versión>.ipk` con `ares-package` |
| `npm run fase0:install` | Lo anterior + instala y abre en la TV `tv` (`TV=<nombre>` para otra) |
| `npm run fase0:recibir` | Recibe en el PC el informe que manda la TV |
| `npm run fase0:conectar -- <ip>` | Comprueba desde el PC que la TV acepta conexiones (TCP, TLS, mDNS) |
| `npm run fase0:memoria-tv -- <tv>` | Memoria real de los procesos de la TV cada 30 s |
| `npm run fase0:pc` | Ejecuta el servicio de la fase 0 en el PC (con un `webos-service` falso) |

Por qué Preact: 4,5 KB comprimidos, funciona en Chromium 68+, JSX con esbuild sin plugins y señales para que mover
el foco o el progreso no vuelva a pintar la pantalla (el foco es un atributo en el DOM). La app entera ocupa 18 KB de
JS comprimido (límite: 250 KB).

Licencia GPL-3.0 (la del repositorio). Dependencias: Preact y @preact/signals (MIT), youtubei.js (MIT), node-fetch 2 (MIT), @noble/curves y
@noble/hashes (MIT), multicast-dns (MIT). Fuentes Inter y Space Grotesk (OFL) dentro del paquete.
