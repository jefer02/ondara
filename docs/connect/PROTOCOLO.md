# Ondara Connect — protocolo v2

El teléfono (o cualquier cliente: una futura app de webOS) controla Ondara TV como Spotify Connect. Este documento
basta para implementar un cliente compatible. La implementación de referencia está en `core/connect` (Kotlin, JVM pura)
y sus pruebas (`core/connect/src/test`) usan los mismos vectores que aquí, calculados también con una implementación
independiente en Python.

Principios:

- **Nada de credenciales**: nunca viajan cookies, contraseñas ni tokens de YouTube, Spotify o servidores propios. Solo
  ids públicos de YouTube Music, títulos, posiciones, volumen y órdenes.
- **Nadie sin emparejar** pasa del saludo: sin el secreto del emparejamiento solo se puede pedir un código.
- **Todo se valida** (tipo, tamaño y rango); lo desconocido se rechaza.
- **Sin registros sensibles**: ni el código, ni el secreto, ni las claves de sesión se escriben en registros.

## 1. Descubrimiento (mDNS / DNS-SD)

| Campo | Valor |
|---|---|
| Tipo de servicio | `_ondara._tcp` (dominio `local.`) |
| Nombre de instancia | nombre del televisor (≤ 40 caracteres, p. ej. «Sala») |
| Puerto | 47810 si está libre; si no, uno cualquiera (usar siempre el del registro SRV) |
| TXT `v` | versión del protocolo que habla la TV (`2`; las de la primera entrega dicen `1`) |
| TXT `id` | id aleatorio de la TV: 32 caracteres hexadecimales en minúscula |

La TV anuncia el servicio mientras la app está a la vista o suena música (se deja de anunciar tras 60 s sin ninguna de
las dos). El `id` del TXT es solo una pista: el cliente comprueba que el `id` del saludo (§3) coincide y, si no, corta
(`wrong_tv`).

## 2. Transporte

WebSocket (RFC 6455) sobre TCP, sin TLS, en la red local:

- Petición: `GET /ondara HTTP/1.1` con `Host`, `Upgrade: websocket`, `Connection: Upgrade`,
  `Sec-WebSocket-Version: 13` y `Sec-WebSocket-Key` (16 bytes en base64). `Origin` se ignora (la seguridad no depende
  de él). Cualquier otra ruta, método o versión → `400 Bad Request` y cierre.
- Sin extensiones (bits RSV a 0) ni subprotocolos. El cliente enmascara todas sus tramas; la TV nunca enmascara.
- La TV solo acepta direcciones de red local: IPv4 privadas (10/8, 172.16/12, 192.168/16), enlace local
  (169.254/16, fe80::/10), bucle y ULA IPv6 (fc00::/7).
- Límites (si se pasan, la TV cierra con el código indicado):

| Límite | Valor | Cierre |
|---|---|---|
| Cabeceras HTTP | 8 KiB y 40 líneas | 1009 / 400 |
| Apretón de manos completo | 10 s | — |
| Trama o mensaje antes de autenticar | 4 KiB | 1009 |
| Trama o mensaje después de autenticar | 256 KiB + 24 bytes | 1009 |
| Tramas de control | ≤ 125 bytes, sin fragmentar | 1002 |
| Longitudes no mínimas, opcode desconocido, sin máscara | — | 1002 |
| Texto que no es UTF-8 | — | 1007 |
| Ritmo | ráfaga de 40 mensajes, 20 por segundo sostenidos | 1008 |
| Autenticarse | 30 s desde el saludo (el código en pantalla amplía el plazo) | 1008 |
| Silencio | ping tras 15 s sin recibir nada; cierre si sigue el silencio otros 15 s | 1001 |
| Conexiones | 8 simultáneas; 4 teléfonos autenticados | se cierra / `full` |

Los fragmentos se reensamblan (las tramas de control pueden ir entre fragmentos) y la suma cuenta para el límite.
Responda siempre a los `ping` con `pong` (los navegadores lo hacen solos).

## 3. Mensajes en claro (antes de autenticar)

Tramas de **texto** con un objeto JSON y el tipo en `t`. Los binarios y `{t}` desconocidos se rechazan. Base64 es el
estándar (RFC 4648 §4, con relleno). Los ids son 32 caracteres hexadecimales en minúscula, aleatorios por instalación.
Los nombres tienen 1–40 caracteres sin caracteres de control.

| `t` | Sentido | Campos |
|---|---|---|
| `hello` | TV → cliente, al abrir | `v` (versión de la TV), `min` (mínima que acepta), `id`, `name`, `nonce` (32 bytes) |
| `auth` | cliente → TV | `v`, `id` (del cliente), `name`, `nonce` (32 bytes), `proof` (32 bytes) |
| `auth_ok` | TV → cliente | `proof` (32 bytes). Desde aquí todo va cifrado (§5) |
| `pair_request` | cliente → TV | `v`, `id`, `name` |
| `pair_shown` | TV → cliente | `expiresInMs` (≤ 600000; hoy 120000) |
| `pair_spake` | cliente → TV | `msg`: punto T (65 bytes) |
| `pair_spake_reply` | TV → cliente | `msg`: punto S (65 bytes), `confirm`: cB (32 bytes) |
| `pair_confirm` | cliente → TV | `confirm`: cA (32 bytes) |
| `pair_ok` | TV → cliente | — (a continuación el cliente manda `auth`) |
| `pair_cancel` | cliente → TV | — |
| `error` | TV → cliente | `code`, `retryAfterMs` opcional. La TV cierra después |

Ejemplo: `{"t":"hello","v":1,"min":1,"id":"fedcba9876543210fedcba9876543210","name":"Sala","nonce":"AAECAwQF…"}`

Versiones: el cliente rechaza la TV si `min` > su versión; la TV responde `version` si el `v` del cliente es menor que
su `min`. Dentro de una versión mayor se pueden añadir campos: **los campos desconocidos se ignoran**, los tipos
desconocidos se rechazan.

| Versión | Cambios |
|---|---|
| 1 | Primera entrega. |
| 2 | Órdenes `queue_add` y `queue_next`; campo `radio` en `transfer`. La TV saluda con `v: 2, min: 1`: sigue aceptando clientes v1. Un cliente v2 **no** manda órdenes de cola a una TV cuyo `hello.v` sea 1 (respondería `unknown_type` sin `ref`); en su lugar avisa de que hay que actualizar la TV, o usa `transfer` si en la TV no suena nada. |

## 4. Emparejamiento (SPAKE2 con un código de 6 dígitos)

1. El cliente manda `pair_request`. Si la TV está bloqueada responde `locked` con `retryAfterMs`; si ya hay un código
   en pantalla, `busy`.
2. La TV genera un código aleatorio de 6 dígitos (000000–999999), lo muestra encima de cualquier pantalla con el nombre
   del teléfono y la cuenta atrás, y responde `pair_shown`.
3. El usuario escribe el código en el cliente. El cliente calcula T y manda `pair_spake`.
4. La TV calcula S, la clave y su confirmación cB y manda `pair_spake_reply`.
5. El cliente comprueba cB. Si no cuadra, el código era otro: manda `pair_cancel` y termina (`bad_code`). Si cuadra,
   manda `pair_confirm` con cA.
6. La TV comprueba cA, guarda el secreto y responde `pair_ok`; si no cuadra, `bad_code` y cierre.
7. El cliente guarda el secreto y manda `auth` (§5) en la misma conexión.

**Por qué SPAKE2 y no ECDH + HMAC del código**: con un Diffie-Hellman sin autenticar confirmado con el código, quien se
ponga en medio en la red obtiene una confirmación con la que prueba el millón de códigos sin conexión y luego entra.
Con SPAKE2 (un PAKE) cada intento en línea comprueba **un único** código y lo intercambiado no permite probar otros
después. Cada intento usa un código nuevo y lo muestra en la pantalla de la TV.

**Límite de intentos** (en la TV, global, no por IP): cuenta como fallo todo emparejamiento que no termina bien (código
erróneo, caducado, cancelado con Atrás en la TV, conexión cortada a medias, mensaje fuera de orden). Cada 5 fallos
seguidos bloquea 30 s, y cada bloqueo dobla el anterior hasta 1 h. Un emparejamiento correcto lo reinicia.

### Cálculo (RFC 9382 con P-256, SHA-256, HKDF-SHA256 y HMAC-SHA256)

- Curva: NIST P-256 (secp256r1), puntos SEC1 sin comprimir (`04 ‖ X ‖ Y`, 65 bytes). Se rechaza un punto que no
  está en la curva (P-256 tiene cofactor 1) y un resultado K en el infinito.
- A = id del cliente, B = id de la TV (sus 32 caracteres en ASCII).
- `w = int(SHA-256("ondara/connect/1 pin:" ‖ código)) mod n` (el código como 6 caracteres ASCII).
- M y N: `x = int(SHA-256(semilla ‖ byte contador)) mod p` con el primer contador (desde 0) cuyo `x³ − 3x + b` sea
  cuadrado; `y` = su raíz (`rhs^((p+1)/4) mod p`), la par. Semillas `"ondara/connect/1 M"` y `"ondara/connect/1 N"`
  (en ambos casos sirve el contador 0):
  - `M = 0464cc31cad86d5073e91a436551bf8c43efbbb8d65852b2f3dd4dea9d893bcace8d692c3075f5e7a940bd62d74bd50383295aca9929a01485f9df8304b7b9f97e`
  - `N = 04edb5ec8b81017cf4ae9fcfc36fb2a102fefe507c19f68df97672875e7514acd07bb42dffd29699909f7c8d12de457b82e90fd9530d4734cbdfbd533a98c05d9a`
- Cliente: `x` aleatorio en [1, n−1], `T = x·G + w·M`. TV: `y` aleatorio, `S = y·G + w·N`.
- Cliente: `K = x·(S − w·N)`. TV: `K = y·(T − w·M)`.
- `TT = len(A)‖A ‖ len(B)‖B ‖ len(T)‖T ‖ len(S)‖S ‖ len(K)‖K ‖ len(w)‖w`, cada longitud en 8 bytes
  little-endian, `w` como 32 bytes big-endian, T/S/K en SEC1 sin comprimir.
- `H = SHA-256(TT)`; `Ke = H[0..16)`, `Ka = H[16..32)`.
- `KcA ‖ KcB = HKDF(sal vacía, IKM = Ka, info = "ConfirmationKeys", 32 bytes)` (16 + 16).
- `cA = HMAC(KcA, TT)` (cliente), `cB = HMAC(KcB, TT)` (TV). Comparación en tiempo constante.
- **Secreto del emparejamiento** `K_pair = HKDF(sal vacía, IKM = Ke, info = "ondara/connect/1 pairing key", 32)`.

HKDF con sal vacía equivale a una sal de 32 ceros (RFC 5869).

### Vectores de prueba

```
código       123456
A (cliente)  0123456789abcdef0123456789abcdef
B (TV)       fedcba9876543210fedcba9876543210
w            0e0fbd1eb3d87b1e91924c3280b9344d45b4859396041cd949cc3c517be580de
x            2d711642b726b04401627ca9fbac32f5c8530fb1903cc4db02258717921a4881  (= SHA-256("x") mod n)
y            a1fce4363854ff888cff4b8e7875d600c2682390412a8cf79b37d0b11148b0fa  (= SHA-256("y") mod n)
T            04f043d73c0afe51bd9aa2490f883b4a0eb0a7df55bcfb657ce6d860aad0add81e0651fda1833cf3eab64c2dc0c4b08d59f27c43c190cb664590e4546f5bdf2a84
S            0422ddb1c967009e121003d1550f30a79c6421a43aaba59005f8f8b944a26aa5196df718dfc28ed3974793e5a35e4766fd381d45ff09abbe6647a30563847011e9
K            0444006b1022da6275c58d17ef828e3dbc71f450fddafb0d86bc6892560c6dfb3f7b541aab4adaa2e9e584641af8489591a33959e68768052e330041544e5f725b
cA           2561479949e8c494fa68b8560a1f0aafcf241ecfe5f086a9bd287c6fe67c9ee9
cB           765c39d23b4d1ba23470b675b76162876747df417926de2e8404823d5b73087c
K_pair       83e4c9d92eb26eeb6ceca43c6aa933c29affb3e83ced5d5cbc345e67b5ffab82
```

## 5. Autenticación de cada conexión y canal cifrado

Con el secreto guardado `K` (= `K_pair`), `lp(x)` = longitud de x en 4 bytes big-endian ‖ x:

- `proof_cliente = HMAC(K, lp("ondara/connect/1 auth phone") ‖ lp(idTV) ‖ lp(idCliente) ‖ lp(nonceTV) ‖ lp(nonceCliente))`
- `proof_TV = HMAC(K, lp("ondara/connect/1 auth tv") ‖ …mismos campos…)` — el cliente lo comprueba (si no cuadra,
  la TV no es la emparejada: cortar).
- Si la TV no conoce el id: `unpaired`. Si la prueba no cuadra: `bad_auth`. En ambos casos el cliente debe olvidar el
  secreto y ofrecer emparejar de nuevo.
- Claves de sesión: `HKDF(sal = nonceTV ‖ nonceCliente, IKM = K, info = "ondara/connect/1 session", 64)` →
  bytes 0–31 cliente→TV, 32–63 TV→cliente.

Tras `auth_ok` todo va en tramas **binarias**: `seq` (8 bytes big-endian) ‖ AES-256-GCM(clave del sentido,
nonce = 4 bytes a cero ‖ seq, AAD = `"ondara/connect/1"`, texto = JSON UTF-8), etiqueta de 16 bytes al final. `seq`
empieza en 0 en cada sentido y sube de 1 en 1; un número distinto del esperado, una etiqueta que no cuadra o un texto
en claro cierra la conexión (1008).

**Por qué cifrar y no solo firmar**: no viajan credenciales, pero sí lo que se busca y lo que suena, y las órdenes
controlan el televisor. AES-GCM da integridad, confidencialidad y antirrepetición con el mismo coste que un HMAC por
mensaje y está en la JDK, en Android 8+ y en Web Crypto.

Vector (con `K_pair` de arriba, nonceTV = bytes 0x00…0x1f, nonceCliente = bytes 0x20…0x3f):

```
proof_cliente  40489b60c152acbfac8ba9cb4e7bc99d548f664b68ee4493dcaa3a19f187969d
proof_TV       82518c25108ceb5e294936c090509d654e2f093736bfa20792a1b93fc293fe79
cliente→TV     c738963470e09c81e186e527172dd21a2027eb74ac3f02188bd37a7477d06bad
TV→cliente     f9111161fc594e206f742be392e33044561fc96e44b1585ba3ed89b922fbd9b3
trama 0 de {"t":"play","ref":1} (cliente→TV)
               0000000000000000d985bebe2cc46435ca300b04e3839857aba984f7a140a9f7bdeef4eadf3d8bfdddabcadb
```

## 6. Mensajes cifrados

JSON con `t`. Los campos con valor por defecto se mandan siempre; los nulos se omiten.

### Pista (`Track`)

| Campo | Tipo | Regla |
|---|---|---|
| `id` | texto u omitido | videoId público de YouTube: `[A-Za-z0-9_-]{11}`. Omitido si la canción no es pública (local o de un servidor propio) |
| `title`, `artist` | texto | ≤ 300 caracteres, sin caracteres de control |
| `album` | texto u omitido | ≤ 300 |
| `artworkUrl` | texto u omitido | `https`, puerto 443, sin usuario, ≤ 600 caracteres, host `ytimg.com`, `googleusercontent.com`, `ggpht.com` o `scdn.co` (o subdominios). Nunca direcciones de la red local (podrían llevar tokens de un servidor propio) |
| `durationMs` | entero | 0 – 86 400 000 |
| `video` | booleano | es un vídeo musical |

### Órdenes (cliente → TV)

Todas llevan `ref` (entero ≥ 0 que elige el cliente) y la TV responde `ack` con el mismo `ref`.

| `t` | Campos | Efecto |
|---|---|---|
| `play` / `pause` | — | Reanuda o pausa (no alterna: repetirla no cambia nada) |
| `next` / `previous` | — | Siguiente / anterior |
| `skip_to` | `index` 0–9999 | Salta a esa posición absoluta de la cola (`not_found` si no existe) |
| `seek` | `positionMs` 0–86 400 000 | Busca (se ajusta a la duración) |
| `volume` | `level` 0–100 | Volumen del televisor de 0 a `volume.max`; `unsupported` si es fijo |
| `play_media` | `kind` (`song`, `video`, `album`, `playlist`), `id`, `track` opcional | Reproduce contenido público de YouTube Music. `song`/`video`: id de 11; `album`: `MPREb_…`; `playlist`: `[A-Za-z0-9_-]{2,80}`. Si va `track`, su `id` debe ser el mismo |
| `transfer` | `items` (1–100 pistas, todas con `id`), `index`, `positionMs`, `playing`, `radio` (v2, por defecto `false`) | Sustituye la cola de la TV y sigue en `index`/`positionMs`. El teléfono se pausa cuando llega el `ack`. Con `radio` (solo con 1 pista) la TV arranca su propia radio de esa canción, como el teléfono; una TV v1 ignora el campo y reproduce la pista con su cola extensible |
| `queue_add` (v2) | `items` (1–100 pistas, todas con `id`) | «Añadir a la cola»: al final de la cola de la TV. Si la TV no tiene cola, empieza a sonar |
| `queue_next` (v2) | `items` (1–100 pistas, todas con `id`) | «Reproducir a continuación»: las pistas, en su orden, justo después de la actual. Sin cola, empiezan a sonar |
| `search_text` | `text` 1–120 caracteres sin controles | Abre Buscar en la TV y escribe el texto |
| `state_request` | — | La TV manda `state` |

### Eventos (TV → cliente)

| `t` | Campos |
|---|---|
| `state` | `rev` (sube con cada envío), `track` u omitido, `index` (−1 sin cola), `queueSize`, `playing`, `buffering`, `positionMs`, `durationMs`, `canNext`, `canPrevious`, `upcoming` (≤ 20 pistas; la primera está en `index + 1`), `lyrics` (la canción admite letra), `videoOn` (el vídeo se ve en pantalla), `volume` u omitido (`level`, `max` 1–100, `fixed`) |
| `position` | `positionMs`, `durationMs`, `playing` — una vez por segundo mientras suena y tras cada `seek` |
| `ack` | `ref`, `ok`, `error` opcional |
| `error` | `code` — mensaje ilegible o de tipo desconocido. Tras 20 rechazos la TV cierra |

`state` se manda al autenticar, en cada cambio (como mucho 4 por segundo) y cuando se pide; entre `position` el
cliente extrapola la posición con su reloj si `playing`.

### Comportamiento del cliente de referencia (teléfono, como Spotify Connect)

No forma parte del formato, pero una app de webOS debería imitarlo para que se sienta igual:

- **Elegir el televisor transfiere**: al autenticarse tras elegirlo (o emparejarlo), si el cliente tiene cola manda
  `transfer` con la pista, la posición y si sonaba o no, y se pausa cuando llega el `ack` (también si la TV la
  rechaza: la música ya es de la TV). Si no tiene nada, adopta lo que suena en la TV. Una **reconexión automática**
  de la misma sesión (corte de red) no vuelve a transferir.
- **Mientras dura la sesión todo va a la TV**: tocar una canción de una lista (búsqueda, álbum, playlist, Inicio,
  Biblioteca…) manda `transfer` con esa lista (hasta 100 pistas alrededor) y la tocada en `index`; Aleatorio sortea
  la lista; una radio manda `transfer` de una pista con `radio`; «Añadir a la cola» y «Reproducir a continuación»
  usan `queue_add`/`queue_next`; play/pausa, siguiente, anterior y buscar van como órdenes. Nada suena en el cliente.
- **Lo que no puede salir no sale**: canciones locales o de servidores propios no tienen id público. Si la tocada es
  una de ellas, el cliente avisa («Esta canción solo puede sonar en el teléfono») y no la reproduce a escondidas; en
  una lista, las no públicas se saltan.
- **Soltar la TV** («Desconectar», o cerrar la app del cliente) no la para: sigue sonando y el cliente vuelve a su
  estado local, en pausa.
- **«Este teléfono» recupera la música**: el cliente arma su cola con `track` + `upcoming` del último `state` (solo
  ids públicos), en la posición extrapolada y sonando o en pausa como en la TV; manda `pause` y cierra la sesión.
- **El reproductor del cliente muestra la TV** (no es un modo aparte): portada, título, progreso extrapolado, cola
  (`upcoming`) y letra sincronizada con esa posición. Aleatorio y repetir no viajan en esta versión: el cliente los
  enseña desactivados. Con `volume` no fijo, las teclas de volumen del cliente mandan `volume`; con `fixed`, no.
- **Al volver a abrir la app** el cliente puede reconectar con la última TV **sin transferir**: si el primer `state`
  dice que suena algo (y el cliente está callado) lo adopta; si no, cierra sin cambiar nada. Nunca empareja solo.

## 7. Códigos de error

`unpaired`, `bad_auth`, `locked` (con `retryAfterMs`), `busy`, `bad_code`, `expired`, `cancelled`, `version`,
`bad_message` (JSON roto o tipos equivocados), `unknown_type`, `invalid` (fuera de rango o formato), `unavailable`,
`not_found`, `unsupported`, `full`. Siempre `[a-z_]{1,32}`.

## 8. Permisos de Android

- Hoy (targetSdk 36): NSD y el WebSocket solo necesitan `INTERNET`. No hace falta `MulticastLock` ni
  `CHANGE_WIFI_MULTICAST_STATE`: NsdManager usa el demonio mDNS del sistema. **No** se pide `ACCESS_LOCAL_NETWORK`.
- Al subir a targetSdk 37 (Android 17): declarar `android.permission.ACCESS_LOCAL_NETWORK` en los manifiestos de `:app`
  y `:tv` y pedirlo en tiempo de ejecución justo antes de usar Ondara Connect (al abrir el selector de dispositivos en
  el teléfono; al activar el servidor en la TV). Sin él, la búsqueda NSD y las conexiones a la red local fallan: el
  selector debe explicarlo y ofrecer el permiso. Los comentarios de ambos manifiestos señalan el sitio.

## 9. Notas para webOS

- Web Crypto ofrece ECDH P-256, HKDF, HMAC y AES-GCM, pero no suma de puntos: SPAKE2 necesita aritmética de curva
  (p. ej. una biblioteca pequeña de P-256 en JS con BigInt). Compruébela con los vectores del §4.
- La app de webOS es cliente: no anuncia nada. Si el sistema no expone mDNS a la app, se puede escribir la IP y el
  puerto que muestra Ajustes › Teléfonos conectados en la TV (pendiente: mostrar la IP allí).
- Un navegador no deja fijar cabeceras del apretón: basta con lo que manda (`Origin` se ignora).
