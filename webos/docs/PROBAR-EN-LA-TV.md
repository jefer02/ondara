# Cómo probar la app de la fase 0 en tu televisor LG

Esta app («Ondara Pruebas LG») **no es Ondara TV**. Solo mide en tu televisor lo que decide cómo se construye la app
de verdad: si la TV puede sacar la música de YouTube sola, qué vídeo reproduce, si el teléfono puede conectarse y qué
pasa al salir. Tarda unos 10 minutos más la prueba de memoria (30 min, opcional pero importante).

Necesitas: el televisor LG (webOS 22 o posterior; si es de 2020–2021 también sirve para saber si entra en nivel Bajo),
este computador en la **misma red** y una cuenta gratuita de desarrollador de LG. No hace falta hacer *root*.

## 1. Activar el modo desarrollador (una vez)

1. En el computador, crea una cuenta en <https://webostv.developer.lge.com> (botón *Sign in* → *Create account*).
2. En el televisor abre **LG Content Store**, busca **Developer Mode** e instálala.
3. Abre *Developer Mode*, entra con esa cuenta y activa **Dev Mode Status**. La TV se reinicia.
4. Vuelve a abrir *Developer Mode*: activa **Key Server** y apunta la **IP** que aparece (p. ej. `192.168.1.50`).

> **El modo desarrollador caduca.** La sesión dura hoy hasta **1000 horas** (unos 41 días; la app lo muestra en
> *Remain Session*). Si llega a cero y la TV se reinicia, **se desactiva y borra las apps instaladas así**.
> Para evitarlo abre *Developer Mode* de vez en cuando con la TV conectada a internet y pulsa **EXTEND**. Si ya
> llegó a cero no se puede extender: hay que volver a activarlo e instalar de nuevo.

## 2. Conectar el computador con la TV (una vez)

En la carpeta `webos/` del repositorio:

```bash
npm install
npx ares-setup-device --add tv --info "{'host':'192.168.1.50','port':'9922','username':'prisoner'}"
npx ares-novacom --device tv --getkey      # pide la «Passphrase» que muestra Developer Mode en la TV
npx ares-device --device tv --system-info  # debe mostrar el modelo y la versión de webOS
```

Cambia `192.168.1.50` por la IP que viste en la TV.

## 3. Instalar y abrir la app de pruebas

Abre **dos terminales** en `webos/`:

```bash
# Terminal 1: recibe el informe que manda la TV (déjala abierta)
npm run fase0:recibir

# Terminal 2: compila, empaqueta, instala y abre la app
npm run fase0:install
```

El paquete queda en `webos/dist/Ondara-TV-LG-fase0-0.0.1.ipk`. Si la TV no está como `tv`, usa
`TV=<nombre> npm run fase0:install`. La app manda el informe a la IP de este computador que se detecta al compilar
(se ve arriba en la pantalla); si no es la buena: `FASE0_PC=http://<IP-del-PC>:8787/informe npm run fase0:install`.

## 4. Las pruebas (con el mando)

Muévete con ↑/↓ y pulsa OK. El Magic Remote también sirve: al pasar el puntero se selecciona el botón.

1. **Ejecutar todo** (≈ 5–8 min). Se oye música y se ven trozos de vídeo: es normal. Al final el informe llega
   solo a la terminal 1.
2. Cuando la fila «Servidor para el teléfono» diga una IP, en la terminal 2 ejecuta lo que indica, por ejemplo
   `npm run fase0:conectar -- 192.168.1.50`, y después pulsa **Comprobar conexiones entrantes** en la TV.
3. **Volumen: subir y bajar 1**: fíjate si aparece el indicador de volumen de la TV.
4. **Vida: empezar (servicio con keepAlive)**. Con la música sonando:
   - pulsa **Inicio** (casa), espera 1 minuto escuchando si la música sigue, y vuelve a abrir la app desde la barra;
   - repite cambiando de **entrada** (HDMI) y volviendo;
   - apaga la TV con el mando, espera 1 minuto, enciéndela y abre la app.
   Anota qué oíste; la app guarda lo que puede medir.
5. Repite el paso 4 con **Vida: empezar (servicio sin keepAlive)**.
6. **Sincronía A/V**: mira 60 s y anota si labios y sonido van juntos.
7. **Memoria 30 min**: déjala sola. Opcional, mientras tanto, en la terminal 2: `npm run fase0:memoria-tv -- tv`
   (guarda la memoria real de los procesos de la TV en `webos/fase0-resultados/`).
8. **Enviar informe al PC** al terminar todo.

Atrás dos veces sale de la app (en webOS 6 o posterior la TV pregunta si quieres salir).

## 5. Qué me tienes que pasar

- Los archivos de `webos/fase0-resultados/` (no contienen enlaces firmados, cookies ni claves).
- Lo que oíste/viste en los pasos 3, 4 y 6.
- Si algo no arranca: una foto de la pantalla, o el registro con
  `npx ares-inspect --device tv --app app.ondara.lg.fase0 --open` (consola de la app) y
  `npx ares-inspect --device tv --service app.ondara.lg.fase0.service --open` (servicio).

Para desinstalarla: `npx ares-install --device tv --remove app.ondara.lg.fase0`.
