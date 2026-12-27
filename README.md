<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="branding/ondara-logo-horizontal-inverted.svg">
    <img src="branding/ondara-logo-horizontal.svg" alt="Ondara" width="320">
  </picture>
</p>

# Ondara

*Tu música, en otra frecuencia.*

> La interfaz del tema Ondara, el onboarding y el laboratorio de audio de la v8 se construyeron sobre
> [Mochy Music](https://github.com/realidkroo/Mochy-Music) de realidkroo (GPL-3.0), a su vez derivado de
> ViviMusic y Metrolist. Detalle en [CREDITS.md](CREDITS.md).

Cliente de música para Android **gratuito, sin anuncios y de código abierto** que reproduce el
catálogo público de YouTube Music, con descargas offline, letras sincronizadas palabra por palabra
y un sistema de temas que cambia toda la interfaz.

> Estado: v0.3.24 (ver `version.properties`). Se publica en las [releases de GitHub](../../releases); las pruebas
> automáticas cubren reproducción, descargas, backups y red, pero no sustituyen a probar en un teléfono
> (ver "Lo que no se pudo verificar" en [AGENT.md](AGENT.md)).

## Qué incluye

- **Inicio** con las estanterías de YouTube Music, moods y charts; **búsqueda** con sugerencias en vivo, filtros e historial.
- Pantallas de **álbum, artista y playlist**; **biblioteca** local con favoritos, playlists, historial y descargas.
- **Reproductor** con transición compartida mini ↔ completo guiada por el gesto, cola reordenable,
  shuffle, repeat, temporizador de sueño, reproducción en segundo plano, notificación y pantalla de bloqueo.
- **Letras sincronizadas** (KuGou palabra a palabra, LRCLIB por línea, YouTube Music como texto).
- **8 temas** — Ondara, Cupertino, Mono, Vinilo, Neón, Dinámico, Tinta y Spotify — definidos en JSON, con galería en
  vivo, transición animada, **editor** y exportación/importación.
- **Descargas offline** con límite configurable (10.000 canciones por defecto, como Spotify), tope de
  almacenamiento en GB, modo sin conexión real (sin red en catálogo, reproductor ni canvas) y descarga
  automática de favoritas. Crossfade de igual potencia, gapless, normalización de volumen, ecualizador,
  radio infinita (*Ondara Flow*), widget y Android Auto.
- Importación de playlists de YouTube Music y de CSV (Exportify/Spotify); backup local con cifrado opcional
  (AES-256-GCM) y restauración todo o nada.
- **Servidores propios** (Navidrome, Jellyfin, Subsonic) también por `http://` en la red de casa, con aviso.
- La **cola** se conserva al cerrar la app y se restaura en pausa.
- **Cero telemetría.** Sin Firebase. Los informes de fallos son opcionales y se quedan en el dispositivo.

## Compilar e instalar

Requisitos: JDK 21 y Android SDK (plataforma `android-37.0`).

```bash
./gradlew :app:assembleDebug     # app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug           # instala en el dispositivo conectado por adb
```

Otros comandos útiles:

```bash
./gradlew test testDebugUnitTest                      # tests
./gradlew :core:designsystem:recordRoborazziDebug     # screenshots de cada tema
./gradlew detekt :app:lintDebug                       # análisis estático
./gradlew :benchmark:connectedBenchmarkReleaseAndroidTest   # rendimiento (requiere dispositivo)
```

## Arquitectura

Clean Architecture por módulos (`feature → domain ← data → source`), MVI, Hilt, Room, DataStore,
Media3, Ktor + kotlinx.serialization y Jetpack Compose sin Material 3. Detalles en
[AGENT.md](AGENT.md); el sistema de diseño está documentado en [DESIGN.md](DESIGN.md).

## Crear un tema

Copia uno de `core/designsystem/src/main/assets/themes/*.json`, cambia `id`, `name` y los tokens, e
impórtalo desde **Temas → Importar** (o usa el editor integrado). Un tema controla colores,
tipografía, formas, blur, curvas de animación, layout del reproductor, navegación y fondo.

## Descargo de responsabilidad

Ondara **no aloja ningún contenido**. Reproduce enlaces públicos de YouTube / YouTube Music, que
siguen siendo propiedad de sus respectivos dueños. El uso de clientes no oficiales puede ir contra
los Términos de Servicio de YouTube; este proyecto es **educativo y de uso personal**, y no está
afiliado a Google ni a YouTube.

**Apoya a los artistas**: suscríbete a YouTube Music Premium, compra su música y ve a sus conciertos.

El repositorio no contiene claves, cuentas ni tokens.

## Agradecimientos

Ondara se apoya en las ideas y la ingeniería inversa de otros proyectos. El modo experimental de Spotify
(`source/spotify/WebCookieAuthProvider.kt`, `PathfinderLibrary.kt`) **adapta código GPL-3.0** de Echo Music y
Metrolist; cada archivo lo indica en su cabecera con el archivo de origen.

| Proyecto | Qué se tomó |
|---|---|
| [Mochy Music](https://github.com/realidkroo/Mochy-Music) de realidkroo (GPL-3.0) | Ondara toma de Mochy el diseño y las animaciones del onboarding (tarjeta de identidad, tutorial interactivo), la interfaz del tema Ondara (inicio con héroe, minirreproductor, píldora de navegación, reproductor y búsqueda) y el laboratorio de audio. Los archivos adaptados lo indican en su cabecera. |
| ViviMusic (GPL-3.0) | Proyecto del que Mochy es fork; sus créditos se mantienen a través de Mochy. |
| [Echo Music](https://github.com/EchoMusicApp/Echo-Music) (GPL-3.0) | Referencia funcional: rotación de clientes de InnerTube, resolución con fallback, agregación de proveedores de letras, crossfade de igual potencia. **Código adaptado**: inicio de sesión de Spotify por cookie `sp_dc` (TOTP) y consultas Pathfinder de la biblioteca. |
| [Metrolist](https://github.com/MetrolistGroup/Metrolist) (GPL-3.0) | Base de Echo Music; mapa de endpoints de InnerTube (biblioteca, historial, *likes*) y el enfoque de inicio de sesión por WebView. **Código adaptado**: `spotlib` (TOTP, `client-token`, Pathfinder). |
| [ytmusicapi](https://github.com/sigma67/ytmusicapi) (MIT) | Referencia del cálculo `SAPISIDHASH` y de los endpoints autenticados de YouTube Music. |
| [MusicBrainz](https://musicbrainz.org) | API pública de etiquetas de género para el perfil. |
| [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) (GPL-3.0) | Dependencia: descifrado de firmas y extracción de streams. |
| [LRCLIB](https://lrclib.net) | API pública de letras sincronizadas. |
| KuGou | Letras KRC; el esquema de decodificación (XOR de 16 bytes + zlib) es conocimiento público de la comunidad. |
| [libsoxr](https://sourceforge.net/projects/soxr/) 0.1.3 (LGPL-2.1+) | **Código incluido** en `core/dsp/src/main/cpp/third_party/soxr` (motor CR64, FIFO preasignadas): re-muestreo VHQ de fase lineal del motor v7. Fuentes, avisos y reglas de compilación incluidos para reconstruir y reenlazar `libondara_dsp.so` (ver `README.ondara.md`). |
| [FFmpeg](https://ffmpeg.org) (LGPL-2.1+) vía [jellyfin-media3-ffmpeg-decoder](https://github.com/jellyfin/jellyfin-androidx-media) | Dependencia: decodificadores de respaldo (ALAC, Opus, etc.) cuando el teléfono no los trae. |
| [AutoEq](https://github.com/jaakkopasanen/AutoEq) (MIT) | Perfiles de ecualización de auriculares del ecualizador. |
| Tablas de dither de [SoX](https://github.com/chirlu/sox) (GPL-2.0+/LGPL) | Coeficientes de conformado de ruido Lipshitz (44,1 kHz) y Shibata (48 kHz). |
| libusb | **No se usa.** El controlador USB Audio de v6/v7 habla con el kernel por usbfs (URB isócronas) directamente; ver `docs/audio/AUDITORIA_driver_v6.md`. |
| [Haze](https://github.com/chrisbanes/haze) (Apache-2.0) | Dependencia: desenfoque de fondo para las capas de vidrio. |
| [Reorderable](https://github.com/Calvin-LL/Reorderable) (Apache-2.0) | Dependencia: arrastrar para reordenar la cola. |
| Tipografías (SIL OFL) | Space Grotesk, Inter, JetBrains Mono, Doto, Fraunces, Unbounded, Fredoka y Nunito (tema Tinta). |

## Conectar Spotify

Ondara no reproduce desde Spotify: importa tus playlists, canciones guardadas y álbumes y los empareja con
YouTube Music (`TrackMatcher`; lo dudoso queda en *Sin coincidencia* para elegirlo a mano). Hay dos modos, en
Cuenta → Spotify:

- **Oficial (recomendado)**: OAuth PKCE con tu propio Client ID. Crea una app en
  [developer.spotify.com](https://developer.spotify.com/dashboard), añade el *redirect URI*
  `ondara://spotify-callback` y pega el Client ID en Ondara. Limitaciones de Spotify: las apps en modo
  desarrollo solo admiten 5 usuarios dados de alta a mano y la cuenta propietaria necesita Premium.
- **Experimental (desactivado por defecto)**: inicia sesión en la web de Spotify y usa la cookie `sp_dc`.
  Usa APIs internas que pueden romperse o contravenir los términos de Spotify; actívalo bajo tu responsabilidad.

Las credenciales se cifran con Android Keystore (AES-256-GCM). La biblioteca se resincroniza cada 12 h
con WorkManager o a mano desde la hoja de Cuenta.

## Autor

Ondara la creó **Jeferson Manuel Morillo Vallejo**.

- GitHub: [github.com/jefer02](https://github.com/jefer02)
- Instagram: [@morillo9725](https://www.instagram.com/morillo9725)

## Licencia

[GPL-3.0](LICENSE).

## Instalar y actualizar desde GitHub

Descarga el APK de [Releases](https://github.com/jefer02/ondara/releases/latest).
La edición release consulta la última versión estable de GitHub al abrir la app. También puedes
comprobarla desde **Ajustes → Buscar actualizaciones**. Si hay una versión nueva, pulsa **Actualizar**:
el APK se descarga dentro de Ondara y Android pide confirmar la instalación. Si lo solicita,
permite a Ondara instalar aplicaciones.
La consulta manual indica si la app está al día o si no pudo conectarse y permite reintentar.
La edición debug no hace consultas automáticas. No se instalan actualizaciones silenciosamente.

### Publicar otra versión

1. Cambia `version.properties`: por ejemplo, `versionName=0.1.1` y `versionCode=1001`.
   El código es `major * 1000000 + minor * 1000 + patch`; cada componente va de 0 a 999.
   La nueva versión debe ser mayor que todas las ya publicadas.
2. Confirma y sube los cambios a GitHub.
3. Crea y sube la etiqueta correspondiente: `git tag v0.1.1` y `git push origin v0.1.1`.
4. El workflow **Release Android** valida, compila, firma y publica el APK junto con su SHA-256.
   Un commit sin etiqueta no publica una versión. Para reintentar un fallo, usa el workflow
   manual seleccionando la etiqueta; una publicación existente no se sobrescribe.

Los secretos de Actions son `ANDROID_KEYSTORE_BASE64`, `ANDROID_STORE_PASSWORD`,
`ANDROID_KEY_PASSWORD` y `ANDROID_KEY_ALIAS`. La clave debe conservarse para todas las versiones.
Para compilar localmente, Gradle lee `~/.config/ondara/signing/signing.properties`, o la ruta
indicada por `ONDARA_SIGNING_PROPERTIES`, con `storeFile`, `storePassword`, `keyAlias` y `keyPassword`.
`./gradlew :app:assembleRelease` genera el APK firmado; nunca utiliza la firma debug como reemplazo.
Guarda una copia privada de la clave y su contraseña; no las añadas al repositorio.
Una instalación antigua de `app.ondara` firmada con otra clave no puede actualizarse con esta firma:
es necesario desinstalarla primero (se pierden sus datos locales). La edición `.debug` puede coexistir.

## Créditos de terceros

Los proveedores Apple Music/Tidal y el fondo Canvas adaptan ideas y código de
[Echo Music](https://github.com/EchoMusicApp/Echo-Music), bajo GPL-3.0.
