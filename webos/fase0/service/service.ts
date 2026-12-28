// Servicio JS de la app de pruebas (fase 0). Lo arranca webOS al primer luna://app.ondara.lg.fase0.service/<método>.
import fs from 'fs';
import path from 'path';
import crypto from 'crypto';
import {
  connectStart, connectStatus, cryptoProbe, lifeAppend, lifeDir, lifeRead, mediaFormats, memoryProbe, proxyRegister,
  proxyStart, proxyStats, resolverProbe, tlsOutbound,
} from './probes';

declare const __dirname: string;
// eslint-disable-next-line @typescript-eslint/no-var-requires
const Service = require('webos-service');
const SERVICE_ID = 'app.ondara.lg.fase0.service';
const service = new Service(SERVICE_ID);
const started = Date.now();
const dir = lifeDir(__dirname);
lifeAppend(dir, 'inicio node=' + process.version);
process.on('exit', (code: number) => lifeAppend(dir, 'salida código=' + code));
for (const sig of ['SIGTERM', 'SIGINT', 'SIGHUP'] as const) {
  process.on(sig, () => { lifeAppend(dir, 'señal ' + sig); process.exit(0); });
}

let tvId = '';
try { tvId = fs.readFileSync(path.join(dir || __dirname, 'id'), 'utf8').trim(); } catch { /* primera vez */ }
if (!/^[0-9a-f]{32}$/.test(tvId)) {
  tvId = crypto.randomBytes(16).toString('hex');
  try { fs.writeFileSync(path.join(dir || __dirname, 'id'), tvId); } catch { /* sin escritura */ }
}

const ok = (m: any, body: object) => m.respond({ returnValue: true, ...body });
const fail = (m: any, e: any) => m.respond({ returnValue: false, errorText: String((e && e.message) || e).replace(/https?:\/\/\S+/g, '<enlace>').slice(0, 300) });
const handle = (name: string, fn: (payload: any, m: any) => Promise<object> | object) => {
  service.register(name, (m: any) => {
    Promise.resolve().then(() => fn(m.payload || {}, m)).then((r) => ok(m, r), (e) => fail(m, e));
  });
};

handle('info', () => ({
  node: process.version, versiones: { v8: process.versions.v8, openssl: process.versions.openssl, uv: process.versions.uv },
  pid: process.pid, arrancoHaceS: Math.round((Date.now() - started) / 1000), dirVida: dir, idTv: tvId,
}));

handle('resolver', (p, m) => resolverProbe({ videos: p.videos, clients: p.clients, retries: p.retries }, (prog) => {
  if (m.isSubscription) m.respond({ returnValue: true, progreso: prog });
}));

handle('formatos', (p) => mediaFormats(String(p.video || ''), String(p.client || 'VISIONOS')));

handle('proxy', async (p) => {
  const r = await proxyStart(47812);
  const tokens: Record<string, string> = {};
  for (const k of Object.keys(p.urls || {})) tokens[k] = proxyRegister(String(p.urls[k]));
  return { ...r, tokens, ...proxyStats() };
});

handle('proxyStats', () => proxyStats());

handle('conectar', () => {
  let cert: string | undefined;
  let key: string | undefined;
  try {
    cert = fs.readFileSync(path.join(__dirname, 'fase0-cert.pem'), 'utf8');
    key = fs.readFileSync(path.join(__dirname, 'fase0-key.pem'), 'utf8');
  } catch { /* sin certificado */ }
  return connectStart({ port: 47810, tlsPort: 47811, cert, key, name: 'Ondara Pruebas', id: tvId });
});

handle('conexionEstado', () => connectStatus());
handle('tlsSalida', () => tlsOutbound());
handle('cripto', () => cryptoProbe());
handle('memoria', () => memoryProbe());

// Vida: con keepAlive el servicio pide a webOS no cerrarse por inactividad. Late cada 10 s en vida.log.
let activity: any = null;
let beat: ReturnType<typeof setInterval> | null = null;
handle('vida', (p) => new Promise((resolve) => {
  if (!beat) beat = setInterval(() => lifeAppend(dir, 'latido'), 10000);
  lifeAppend(dir, 'vida keepAlive=' + !!p.keepAlive);
  if (p.keepAlive && !activity) {
    service.activityManager.create('keepAlive', (a: any) => { activity = a; lifeAppend(dir, 'actividad creada'); resolve({ keepAlive: true }); });
  } else if (!p.keepAlive && activity) {
    service.activityManager.complete(activity, () => { activity = null; lifeAppend(dir, 'actividad completada'); resolve({ keepAlive: false }); });
  } else {
    resolve({ keepAlive: !!activity });
  }
}));
handle('vidaLeer', () => lifeRead(dir));

// Envía el informe al PC (respaldo si la app no puede por CORS). Solo direcciones de la red local.
handle('enviarInforme', async (p) => {
  const target = String(p.destino || '');
  if (!/^http:\/\/(10|192\.168|172\.(1[6-9]|2\d|3[01]))\.[0-9.]+:\d{2,5}\/informe$/.test(target)) throw new Error('destino no válido');
  // eslint-disable-next-line @typescript-eslint/no-var-requires
  const fetch = require('node-fetch');
  const r = await fetch(target, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(p.informe || {}) });
  return { status: r.status };
});
