# Ondara TV para LG · Fase 0: pruebas técnicas

Estado: **a la espera de las pruebas en un televisor real**. No había ningún LG en la red el 2026-12-28 (mDNS y los
puertos 3000, 3001 y 9922 de 192.168.1.2–40 sin respuesta), así que aquí hay dos cosas separadas:

- **Comprobado en el PC** (Linux x64, mismo router que la TV, Node 12.21.0, 16.19.1 y 20.12.2 oficiales: las
  versiones del servicio JS en webOS 22/23, 24/25 y 26). Sirve para descartar lo imposible, **no** demuestra códecs,
  memoria ni fluidez de la TV.
- **Pendiente en la TV**: lo mide la app `Ondara-TV-LG-fase0-0.0.1.ipk` (guía: [PROBAR-EN-LA-TV.md](PROBAR-EN-LA-TV.md)).

Hasta tener esos resultados **no se elige arquitectura ni se empieza la fase 1**.

## Fuentes oficiales usadas

| Dato | Valor | Fuente |
|---|---|---|
| Motor web | webOS 22 → Chromium 87; 23 → 94; 24 → 108; 25 → 120; 26 → 132; 6.x → 79; 5.x → 68 | webostv.developer.lge.com/develop/specifications/web-api-and-web-engine |
| Node.js del servicio | webOS 22 → 12.21.0; 23 → 12.22.2; 24 → 16.19.1; 25 → 16.20.2; 26 → 20.12.2; 5.0/6.0 → 8.12.0 | …/develop/guides/js-service-basics |
| Vida del servicio | Sale a los **5 s** sin llamadas pendientes ni suscripciones; `activityManager.create("keepAlive")` lo evita; LG pide no tenerlo minutos sin motivo (memoria) | …/develop/guides/js-service-faq y js-service-usage |
| Atrás en la pantalla inicial | webOS ≥ 6: preguntar si salir; ≤ 5: ir al inicio (`webOS.platformBack()` hace ambas) | …/develop/guides/back-button |
| Volumen | `luna://com.webos.audio`: solo `volumeUp`, `volumeDown`, `setMuted` (ACG `audio.operation`); no hay `setVolume` ni `getVolume` documentados | …/develop/references/audio y acg-guide |
| Permisos (ACG) | webOS ≤ 25 no los aplica; 26 los aplica si `requiredACG` existe; ≥ 27 obligatorio | …/develop/guides/acg-guide |
| Modo desarrollador | Caduca; se amplía con EXTEND; al caducar y reiniciar se borran las apps. LG no publica el plazo; hoy la app muestra hasta 1000 h | …/develop/getting-started/developer-mode-app |

## 1. Obtener música y vídeo

### Resultado en el PC

- **Biblioteca**: `youtubei.js` 18.3.0 (LuanRT/YouTube.js, MIT → compatible con GPL-3.0, publicada 2026-10-23,
  dependencias `meriyah`, `fflate`, `@bufbuild/protobuf`).
- **Funciona en el Node de webOS 22**: empaquetada con esbuild (`target=node12`) más `node-fetch` 2 y siete
  *polyfills* pequeños (`btoa/atob`, `structuredClone`, `Array.prototype.at/findLast/findLastIndex`,
  `String.prototype.replaceAll/isWellFormed`, `Object.hasOwn`, `CustomEvent`) busca en YouTube Music (20 canciones),
  extrae y descifra enlaces en Node 12.21.0, 16.19.1 y 20.12.2.
- **Clientes** (rangos inicio/mitad/final del mejor audio; 2026-12-28, IP residencial de Colombia):

  | Cliente | Resultado |
  |---|---|
  | VISIONOS | 24/24 completos en 5 tandas con fetch nativo; con una sesión «envenenada» (ver abajo) fallan todos hasta pedir otra |
  | IOS | 3 de 10 completos; el resto 206 al principio y **403 en la mitad** (igual que en Android) |
  | TV_SIMPLY | 2 de 8 completos |
  | ANDROID_VR | 0 de 2 (403 en la mitad) |
  | TV, WEB, MWEB, ANDROID, WEB_EMBEDDED | sin enlaces (`UNPLAYABLE`, «No valid URL», SABR) |

- **Red mala**: durante una prueba la Wi-Fi del PC perdía ~60 % de paquetes. Sin plazos, el resolver se quedaba
  colgado en una conexión muerta; ahora cada petición tiene 15 s y cada intento 45 s, y la tanda completa (3 clientes ×
  6 canciones) terminó en 5,5 min con los fallos marcados como «network timeout». Esos números no cuentan como tasa
  de éxito de los clientes.
- **Envenenamiento por sesión**: con un mismo `visitor_id` todas las extracciones salen envenenadas o todas bien.
  Por eso el reintento **descarta la sesión** y pide otra (como `StreamStrategy.renew` en Android). La app de la TV
  mide además si `fexp=…52227522` sigue marcando los enlaces malos.
- **CORS**: InnerTube responde **403** a una petición con `Origin: null` (lo que manda una app `file://`), y
  googlevideo solo autoriza `https://www.youtube.com`. Una app web normal **no** puede resolver ni leer los bytes:
  hace falta el **servicio JS** (que no tiene CORS). La app de la TV comprueba si webOS relaja esto.
- **HLS**: el cliente VISIONOS devuelve un manifiesto HLS con H.264 (hasta 1080p, `avc1.640028`) y VP9 (hasta 1080p),
  audio en pistas aparte y segmentos que descargan (200). Si el reproductor nativo de la TV lo acepta, el vídeo no
  necesita MSE ni proxy.

### Pendiente en la TV

Tiempos y tasa de éxito con la IP y la CPU del televisor; si la app puede llamar a YouTube directamente (CORS en webOS).

### Riesgo del descifrado (pedido en §9)

`youtubei.js` necesita ejecutar un trozo del reproductor de YouTube (`base.js`) para descifrar la firma y el
parámetro `n`. Es código externo. Medidas:

1. Se ejecuta **solo en el servicio**, nunca en la interfaz (que mantiene una CSP sin `eval`).
2. Contexto `vm` **vacío**: no recibe ningún objeto del servicio. Pasarle `URL` del anfitrión permitía llegar a su
   `Function` y de ahí a `process`; por eso no se pasa nada.
3. `codeGeneration: { strings: false }`: dentro fallan `eval`, `Function("…")` y `constructor.constructor("…")`.
4. Plazo de 5 s (un bucle infinito se corta) y solo se aceptan textos como resultado.
5. Pruebas: `tests/sandbox-cases.ts` (6 casos, en verde en Node 26, 20.12, 16.19 y 12.21).

Riesgo que queda: `vm` no es una frontera de seguridad del sistema y el código viene de youtube.com (por TLS). Si
alguien controlara ese archivo y encontrara un fallo de V8 para salir del contexto, tendría lo que tiene el
servicio: red y su carpeta, dentro de la jaula de webOS. No hay credenciales del usuario en la TV (§8), así que no
podría robarlas. Android corre el mismo código con NewPipe y Rhino.

## 2. Reproducción

Nada demostrado todavía: los códecs dependen del chip del televisor. La app mide en la TV:

- `canPlayType`, `MediaSource.isTypeSupported` (también con tamaño y fps) y `mediaCapabilities.decodingInfo` para
  AAC, Opus, H.264 720p/1080p/1080p60, VP9 1080p/4K/HDR, AV1 y HEVC;
- audio Opus y AAC reproducidos de verdad (arranque, avance, esperas);
- vídeo progresivo 360p, **HLS nativo** y **MSE con pistas separadas** (H.264 + AAC y VP9 + Opus) a través del
  proxy local del servicio (arranque, fotogramas perdidos, diferencia entre búferes de audio y vídeo, MB/s del proxy);
- 60 s de MSE para juzgar la sincronía a ojo (no se puede medir el desfase real desde JavaScript).

En el PC: el proxy del servicio sirve rangos de 1 MiB de audio y de vídeo 1080p con `Access-Control-Allow-Origin: *`
(206) y rechaza tokens desconocidos (404). Solo acepta destinos `*.googlevideo.com` y escucha en `127.0.0.1`.

## 3. Conexión segura con el teléfono

### Lo que ya existe

`docs/connect/PROTOCOLO.md` **ya** da un canal seguro sin TLS: SPAKE2 (P-256) con el código de 6 dígitos, pruebas
HMAC por conexión y AES-256-GCM con números de secuencia. El teléfono es el cliente y la TV el servidor (WebSocket en
47810, anuncio mDNS `_ondara._tcp`).

### Resultado en el PC

- `shared/connect/crypto.ts` implementa ese protocolo con **@noble/curves 2.5.2 y @noble/hashes 2.5.1** (auditadas;
  aquí no hay criptografía propia). Los **17 vectores** de PROTOCOLO.md cuadran en Node 26, 20.12, 16.19 y **12.21**:
  w, T, S, cA, cB, K_pair, pruebas de autenticación, claves de sesión y la trama AES-GCM. También se rechazan el código
  erróneo y un punto fuera de la curva.
- El servicio escucha en **TCP 47810** y en **TLS 47811** (certificado de usar y tirar solo para la prueba) y anuncia
  `_ondarafase0._tcp` por mDNS (`multicast-dns`). En Node 12.21, `npm run fase0:conectar` desde la IP de la red local
  recibe respuesta por TCP (13 ms) y TLS (10 ms) y encuentra el servicio por mDNS; el servicio cuenta ambas
  conexiones como «red local». En la TV falta ver si la jaula de webOS deja escuchar y usar el puerto 5353.

### Propuesta (a confirmar con la TV)

Orden pedido: 1) servidor TLS en el servicio, 2) servicio que se conecta por TLS al teléfono, 3) cifrado con
biblioteca revisada. Propongo la opción 3 **porque ya es el contrato común**: el servicio de la TV habla el mismo
protocolo SPAKE2 + AES-GCM que Android TV, el teléfono **no cambia** y no hay que repartir certificados (un TLS
autofirmado sin PAKE no protege contra quien se ponga en medio; con PAKE ya no aporta nada). Solo cambio de idea si la
TV no deja escuchar en la red y obliga a la opción 2.

## 4. Vida de la app

Pendiente en la TV. La app mide si la música sigue con la app oculta (Inicio, cambio de entrada, apagado), si la página
se recarga, cuánto vive el servicio con y sin `keepAlive` (registro de latidos cada 10 s) y los eventos
`visibilitychange`, `webOSRelaunch` y `cursorStateChange`.

## 5. Memoria

Pendiente en la TV: 30 min alternando canciones y vídeo HLS. Muestrea el montón JS de la app (`performance.memory`),
el RSS del servicio y `/proc/meminfo`; desde el PC, `npm run fase0:memoria-tv` lee el RSS real de los procesos con
`ares-novacom`. En el PC el servicio ocupa unos 70 MB de RSS en reposo con youtubei.js cargado.

## Decisiones que te pediré después de la prueba

1. **Resolver**: opción A en el servicio JS (la TV no depende del teléfono). Si en la TV falla, te explicaré las
   consecuencias antes de pasar a la B.
2. **Vídeo**: HLS nativo si funciona bien; si no, MSE con proxy local; códec elegido por capacidad medida.
3. **Conexión**: el protocolo actual en un servidor del servicio JS (sin tocar el teléfono).
4. **Mínimo**: webOS 22. webOS 5/6 solo si pasan, en nivel Bajo.

## Reproducir lo del PC

```bash
cd webos && npm install
npm test                                  # vectores y aislamiento en el Node del PC
NODE_COMPAT=/ruta/node-v12.21.0/bin/node:/ruta/node-v16.19.1/bin/node npm test   # y en los de webOS
npm run fase0:build && npm run fase0:pc   # ejecuta el servicio entero en el PC (usar el binario de Node 12 para ser fiel)
```
