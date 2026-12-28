// Pruebas de la fase 0 que corren en el servicio JS del televisor (y en el PC con `npm run fase0:pc`).
// Nada de lo que devuelven estas funciones para el informe contiene enlaces firmados, códigos ni claves.
import fs from 'fs';
import http from 'http';
import net from 'net';
import os from 'os';
import path from 'path';
import tls from 'tls';
import crypto from 'crypto';
import { innertube, nodeFetch, resetSession } from '../../service/lib/youtube';
import { checkVectors } from '../../shared/connect/vectors';

export const DEFAULT_VIDEOS = ['kJQP7kiw5Fk', 'JGwWNGJdvx8', 'fJ9rUzIMcZQ', '60ItHLz5WEA', 'OPf0YbXqDm0', 'RgKAFK5djSk'];
export const DEFAULT_CLIENTS = ['VISIONOS', 'IOS', 'TV_SIMPLY'];
const UA = 'Mozilla/5.0 (Web0S; Linux/SmartTV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/87.0.4280.88 Safari/537.36';

const now = () => Date.now();
const median = (a: number[]) => { if (!a.length) return 0; const s = a.slice().sort((x, y) => x - y); return s[Math.floor(s.length / 2)]; };
const errText = (e: any) => String((e && e.message) || e).split('\n')[0].replace(/https?:\/\/\S+/g, '<enlace>').slice(0, 160);

async function rangeStatus(url: string, from: number, to: number): Promise<{ status: number; bytes: number; ms: number }> {
  const t0 = now();
  try {
    const r = await nodeFetch(url, { headers: { Range: `bytes=${from}-${to}`, 'User-Agent': UA, 'Accept-Encoding': 'identity' }, timeout: 15000 });
    const b = await r.buffer();
    return { status: r.status, bytes: b.length, ms: now() - t0 };
  } catch (e) {
    return { status: -1, bytes: 0, ms: now() - t0 };
  }
}

function pickAudio(info: any): any {
  const fmts = (info.streaming_data && info.streaming_data.adaptive_formats) || [];
  return fmts.filter((f: any) => f.has_audio && !f.has_video).sort((a: any, b: any) => b.bitrate - a.bitrate)[0];
}

export interface ResolveAttempt {
  client: string; video: string; ok: boolean; poisoned: boolean; playability?: string; error?: string;
  itag?: number; mime?: string; kbps?: number; resolveMs?: number; ranges?: string; attempts: number;
  /** La URL lleva fexp=…52227522 (en Android marcaba el 100 % de las extracciones envenenadas). */
  fexp?: boolean;
}

/** Cada intento individual, para medir la correlación fexp ↔ envenenado en la TV. */
const tries: { poisoned: boolean; fexp: boolean; ok: boolean }[] = [];

/** Un intento: extraer, descifrar el mejor audio y pedir el principio, la mitad y el final. */
async function resolveOnce(client: string, video: string): Promise<ResolveAttempt> {
  const t0 = now();
  const yt = await innertube();
  const info = await yt.getBasicInfo(video, { client });
  const ps = info.playability_status && info.playability_status.status;
  if (ps !== 'OK') return { client, video, ok: false, poisoned: false, playability: ps, error: errText(info.playability_status && info.playability_status.reason), attempts: 1 };
  const f = pickAudio(info);
  if (!f) return { client, video, ok: false, poisoned: false, error: 'sin audio adaptativo', attempts: 1 };
  const url: string = await f.decipher(yt.session.player);
  const resolveMs = now() - t0;
  const fexp = /[?&]fexp=[^&]*52227522/.test(url);
  const len = Number(f.content_length || 0);
  const mid = Math.floor(len / 2);
  const a = await rangeStatus(url, 0, 4095);
  const b = await rangeStatus(url, mid, mid + 65535);
  const c = len ? await rangeStatus(url, len - 4096, len - 1) : { status: 0, bytes: 0, ms: 0 };
  const ok = a.status === 206 && b.status === 206 && (c.status === 206 || c.status === 0);
  const poisoned = a.status === 206 && b.status === 403;
  tries.push({ poisoned, fexp, ok });
  return {
    client, video, ok, poisoned, fexp, itag: f.itag, mime: String(f.mime_type).split(';')[0],
    kbps: Math.round(f.bitrate / 1000), resolveMs, ranges: `${a.status}/${b.status}/${c.status}`, attempts: 1,
  };
}

function withTimeout<T>(p: Promise<T>, ms: number, message: string): Promise<T> {
  return new Promise((resolve, reject) => {
    const t = setTimeout(() => reject(new Error(message)), ms);
    p.then((v) => { clearTimeout(t); resolve(v); }, (e) => { clearTimeout(t); reject(e); });
  });
}

/** Como en Android (StreamStrategy.renew): un enlace envenenado se reextrae hasta `retries` veces. */
export async function resolveWithRetries(client: string, video: string, retries: number): Promise<ResolveAttempt> {
  let last: ResolveAttempt | null = null;
  for (let i = 0; i <= retries; i++) {
    try {
      last = await withTimeout(resolveOnce(client, video), 45000, 'el intento tardó más de 45 s');
    } catch (e) {
      last = { client, video, ok: false, poisoned: false, error: errText(e), attempts: 1 };
      if (/reload|session|player/i.test(String(last.error))) resetSession();
    }
    last.attempts = i + 1;
    if (last.ok || !last.poisoned) return last;
    // Envenenado: la asignación va por visitor_id, así que se pide una sesión nueva antes de reintentar.
    resetSession();
  }
  return last!;
}

export async function resolverProbe(opts: { videos?: string[]; clients?: string[]; retries?: number }, progress?: (p: unknown) => void) {
  const videos = (opts.videos && opts.videos.length ? opts.videos : DEFAULT_VIDEOS).filter((v) => /^[A-Za-z0-9_-]{11}$/.test(v)).slice(0, 12);
  const clients = (opts.clients && opts.clients.length ? opts.clients : DEFAULT_CLIENTS).filter((c) => /^[A-Z_]{2,20}$/.test(c)).slice(0, 8);
  const retries = Math.max(0, Math.min(6, opts.retries == null ? 3 : opts.retries));
  const t0 = now();
  const firstSession = now();
  for (let i = 0; ; i++) {
    try { await innertube(); break; } catch (e) { resetSession(); if (i >= 2) throw e; }
  }
  const sessionMs = now() - firstSession;
  const attempts: ResolveAttempt[] = [];
  tries.length = 0;
  for (const client of clients) {
    for (const video of videos) {
      const r = await resolveWithRetries(client, video, retries);
      attempts.push(r);
      if (progress) progress({ hecho: attempts.length, total: clients.length * videos.length, ultimo: `${client} ${video} ${r.ok ? 'OK' : 'falla'}` });
    }
  }
  const perClient = clients.map((client) => {
    const rs = attempts.filter((a) => a.client === client);
    return {
      client,
      bienAlPrimerIntento: rs.filter((a) => a.ok && a.attempts === 1).length,
      bienConReintentos: rs.filter((a) => a.ok).length,
      envenenadosAlFinal: rs.filter((a) => !a.ok && a.poisoned).length,
      errores: rs.filter((a) => !a.ok && !a.poisoned).length,
      total: rs.length,
      intentosTotales: rs.reduce((s, a) => s + a.attempts, 0),
      medianaResolverMs: median(rs.filter((a) => a.resolveMs).map((a) => a.resolveMs!)),
    };
  });
  let search: unknown;
  try {
    const t1 = now();
    const yt = await innertube();
    const s = await yt.music.search('Shakira', { type: 'song' });
    search = { ok: true, canciones: (s.songs && s.songs.contents && s.songs.contents.length) || 0, ms: now() - t1 };
  } catch (e) {
    search = { ok: false, error: errText(e) };
  }
  const fexpStats = {
    intentos: tries.length,
    envenenados: tries.filter((t) => t.poisoned).length,
    envenenadosConFexp: tries.filter((t) => t.poisoned && t.fexp).length,
    buenosConFexp: tries.filter((t) => t.ok && t.fexp).length,
  };
  return { node: process.version, fexp52227522: fexpStats, sesionMs: sessionMs, totalMs: now() - t0, porCliente: perClient, intentos: attempts, busquedaMusica: search };
}

/** Formatos para que la app pruebe la reproducción. Las URL se quedan en la TV (no van al informe). */
export async function mediaFormats(video: string, client: string) {
  if (!/^[A-Za-z0-9_-]{11}$/.test(video)) throw new Error('id inválido');
  const yt = await innertube();
  const info = await yt.getBasicInfo(video, { client });
  if (!info.playability_status || info.playability_status.status !== 'OK') throw new Error('no reproducible: ' + (info.playability_status && info.playability_status.status));
  const sd = info.streaming_data || {};
  const out: any[] = [];
  for (const f of (sd.adaptive_formats || []).concat(sd.formats || [])) {
    if (!f.mime_type) continue;
    let url: string | undefined;
    try { url = await f.decipher(yt.session.player); } catch { url = undefined; }
    if (!url) continue;
    out.push({
      itag: f.itag, mime: f.mime_type, audio: !!f.has_audio, video: !!f.has_video, width: f.width, height: f.height, fps: f.fps,
      bitrate: f.bitrate, contentLength: Number(f.content_length || 0), durationMs: Number(f.approx_duration_ms || 0),
      initRange: f.init_range, indexRange: f.index_range, url,
    });
  }
  return { video, client, hls: sd.hls_manifest_url || null, formats: out };
}

// ---------- Proxy local (MSE necesita los bytes en JS y googlevideo no admite CORS desde file://) ----------
const proxyTokens = new Map<string, string>();
let proxyServer: http.Server | null = null;
let proxyBytes = 0;
let proxyRequests = 0;

export function proxyRegister(url: string): string {
  if (!/^https:\/\/[a-z0-9.-]+\.googlevideo\.com\//.test(url)) throw new Error('solo googlevideo');
  const token = crypto.randomBytes(12).toString('hex');
  proxyTokens.set(token, url);
  if (proxyTokens.size > 64) proxyTokens.delete(proxyTokens.keys().next().value as string);
  return token;
}

export function proxyStart(port: number): Promise<{ port: number }> {
  if (proxyServer) return Promise.resolve({ port });
  return new Promise((resolve, reject) => {
    const srv = http.createServer((req, res) => {
      res.setHeader('Access-Control-Allow-Origin', '*');
      res.setHeader('Access-Control-Allow-Headers', 'Range');
      res.setHeader('Access-Control-Expose-Headers', 'Content-Range, Content-Length');
      if (req.method === 'OPTIONS') { res.writeHead(204); res.end(); return; }
      const m = /^\/p\/([0-9a-f]{24})$/.exec(req.url || '');
      const target = m && proxyTokens.get(m[1]);
      if (!target || req.method !== 'GET') { res.writeHead(404); res.end(); return; }
      proxyRequests++;
      const headers: Record<string, string> = { 'User-Agent': UA, 'Accept-Encoding': 'identity' };
      if (typeof req.headers.range === 'string' && /^bytes=\d+-\d*$/.test(req.headers.range)) headers.Range = req.headers.range;
      nodeFetch(target, { headers, timeout: 30000 }).then((up: any) => {
        const h: Record<string, string> = { 'Content-Type': up.headers.get('content-type') || 'application/octet-stream' };
        const cr = up.headers.get('content-range'); if (cr) h['Content-Range'] = cr;
        const cl = up.headers.get('content-length'); if (cl) h['Content-Length'] = cl;
        res.writeHead(up.status, h);
        up.body.on('data', (c: Buffer) => { proxyBytes += c.length; });
        up.body.pipe(res);
        req.on('close', () => { try { up.body.destroy(); } catch { /* nada */ } });
      }).catch(() => { if (!res.headersSent) res.writeHead(502); res.end(); });
    });
    srv.on('error', reject);
    srv.listen(port, '127.0.0.1', () => { proxyServer = srv; resolve({ port }); });
  });
}

export function proxyStats() { return { peticiones: proxyRequests, bytes: proxyBytes }; }

// ---------- Conexión con el teléfono: ¿puede el servicio escuchar en la red? ----------
interface ListenState { tcp?: string; tls?: string; mdns?: string; conexiones: { origen: string; t: number; tls: boolean }[]; ips: string[] }
const listen: ListenState = { conexiones: [], ips: [] };
let tcpServer: net.Server | null = null;
let tlsServer: tls.Server | null = null;
let mdnsHandle: any = null;

function privateIps(): string[] {
  const out: string[] = [];
  const ifs = os.networkInterfaces();
  for (const name of Object.keys(ifs)) for (const a of ifs[name] || []) if (a.family === 'IPv4' && !a.internal) out.push(a.address);
  return out;
}

function classify(addr: string | undefined): string {
  const a = (addr || '').replace(/^::ffff:/, '');
  if (/^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(a)) return 'red local';
  if (a === '127.0.0.1' || a === '::1') return 'bucle';
  return 'otra';
}

const HTTP_OK = (body: string) => `HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nAccess-Control-Allow-Origin: *\r\nContent-Length: ${Buffer.byteLength(body)}\r\nConnection: close\r\n\r\n${body}`;

export async function connectStart(opts: { port: number; tlsPort: number; cert?: string; key?: string; name: string; id: string }) {
  listen.ips = privateIps();
  const answer = (sock: net.Socket, isTls: boolean) => {
    listen.conexiones.push({ origen: classify(sock.remoteAddress), t: now(), tls: isTls });
    if (listen.conexiones.length > 50) listen.conexiones.shift();
    sock.setTimeout(5000, () => sock.destroy());
    sock.once('data', () => { sock.end(HTTP_OK(JSON.stringify({ ondara: 'fase0', id: opts.id, tls: isTls, node: process.version }))); });
    sock.on('error', () => { /* nada */ });
  };
  if (!tcpServer) {
    await new Promise<void>((resolve) => {
      const s = net.createServer((sock) => answer(sock, false));
      s.on('error', (e: any) => { listen.tcp = 'error: ' + (e.code || errText(e)); resolve(); });
      s.listen(opts.port, '0.0.0.0', () => { tcpServer = s; listen.tcp = 'escuchando en ' + opts.port; resolve(); });
    });
  }
  if (!tlsServer && opts.cert && opts.key) {
    await new Promise<void>((resolve) => {
      try {
        const s = tls.createServer({ cert: opts.cert, key: opts.key, minVersion: 'TLSv1.2' } as any, (sock) => answer(sock, true));
        s.on('error', (e: any) => { listen.tls = 'error: ' + (e.code || errText(e)); resolve(); });
        s.listen(opts.tlsPort, '0.0.0.0', () => { tlsServer = s; listen.tls = 'escuchando en ' + opts.tlsPort + ' (' + process.versions.openssl + ')'; resolve(); });
      } catch (e) { listen.tls = 'error: ' + errText(e); resolve(); }
    });
  } else if (!opts.cert) {
    listen.tls = 'sin certificado de prueba en el paquete';
  }
  if (!mdnsHandle) {
    try {
      // eslint-disable-next-line @typescript-eslint/no-var-requires
      const mdnsLib = require('multicast-dns');
      const m = mdnsLib({ reuseAddr: true, loopback: true });
      const host = 'ondara-fase0-' + opts.id.slice(0, 6) + '.local';
      const service = '_ondarafase0._tcp.local';
      const instance = opts.name + '.' + service;
      const records = () => {
        const ips = privateIps();
        return [
          { name: service, type: 'PTR', ttl: 120, data: instance },
          { name: instance, type: 'SRV', ttl: 120, data: { port: opts.port, target: host, priority: 0, weight: 0 } },
          { name: instance, type: 'TXT', ttl: 120, data: ['v=fase0', 'id=' + opts.id] },
          ...ips.map((ip) => ({ name: host, type: 'A', ttl: 120, data: ip })),
        ];
      };
      m.on('query', (q: any) => {
        if ((q.questions || []).some((x: any) => x.name === service || x.name === instance || x.name === host)) m.respond(records());
      });
      m.on('error', (e: any) => { listen.mdns = 'error: ' + (e.code || errText(e)); });
      m.on('ready', () => { listen.mdns = 'anunciando ' + service; });
      const announce = () => { try { m.respond(records()); } catch { /* nada */ } };
      announce();
      const timer = setInterval(announce, 5000);
      mdnsHandle = { m, timer };
      if (!listen.mdns) listen.mdns = 'iniciado';
    } catch (e) {
      listen.mdns = 'error: ' + errText(e);
    }
  }
  return connectStatus();
}

export function connectStatus() {
  return { ...listen, ips: privateIps() };
}

/** Salida TLS con verificación de certificado (la usa fetch, pero se mide aparte). */
export function tlsOutbound(): Promise<unknown> {
  return new Promise((resolve) => {
    const t0 = now();
    const s = tls.connect({ host: 'music.youtube.com', port: 443, servername: 'music.youtube.com', timeout: 8000 }, () => {
      resolve({ ok: s.authorized, protocolo: s.getProtocol(), ms: now() - t0 });
      s.end();
    });
    s.on('error', (e: any) => resolve({ ok: false, error: e.code || errText(e) }));
    s.on('timeout', () => { resolve({ ok: false, error: 'tiempo agotado' }); s.destroy(); });
  });
}

export async function cryptoProbe() {
  const t0 = now();
  const seal = (key: Uint8Array, nonce: Uint8Array, aad: Uint8Array, plain: Uint8Array) => {
    const c = crypto.createCipheriv('aes-256-gcm', Buffer.from(key), Buffer.from(nonce));
    c.setAAD(Buffer.from(aad));
    return new Uint8Array(Buffer.concat([c.update(Buffer.from(plain)), c.final(), c.getAuthTag()]));
  };
  const r = await checkVectors(seal);
  return { ok: r.every((x) => x.ok), cuadran: r.filter((x) => x.ok).length, total: r.length, fallan: r.filter((x) => !x.ok).map((x) => x.name), ms: now() - t0 };
}

// ---------- Vida del servicio ----------
export function lifeDir(base: string): string {
  const candidates = [path.join(base, 'vida'), path.join(os.tmpdir(), 'ondara-fase0')];
  for (const d of candidates) {
    try { fs.mkdirSync(d, { recursive: true }); fs.writeFileSync(path.join(d, '.w'), '1'); return d; } catch { /* siguiente */ }
  }
  return '';
}

export function lifeAppend(dir: string, event: string) {
  if (!dir) return;
  try {
    const file = path.join(dir, 'vida.log');
    fs.appendFileSync(file, `${now()} ${process.pid} ${event}\n`);
    const st = fs.statSync(file);
    if (st.size > 200000) fs.writeFileSync(file, fs.readFileSync(file, 'utf8').split('\n').slice(-500).join('\n'));
  } catch { /* nada */ }
}

export function lifeRead(dir: string) {
  if (!dir) return { dir: '', lineas: [] as string[] };
  try {
    const lines = fs.readFileSync(path.join(dir, 'vida.log'), 'utf8').trim().split('\n');
    // Resumen por proceso: inicio, último latido y motivo de la última línea.
    const byPid = new Map<string, { inicio: number; ultimo: number; latidos: number; eventos: string[] }>();
    for (const l of lines) {
      const [t, pid, ...ev] = l.split(' ');
      const e = ev.join(' ');
      const cur = byPid.get(pid) || { inicio: Number(t), ultimo: Number(t), latidos: 0, eventos: [] };
      cur.ultimo = Number(t);
      if (e === 'latido') cur.latidos++; else cur.eventos.push(`${new Date(Number(t)).toISOString().slice(11, 19)} ${e}`);
      if (cur.eventos.length > 12) cur.eventos.shift();
      byPid.set(pid, cur);
    }
    const procesos = Array.from(byPid.entries()).slice(-8).map(([pid, v]) => ({
      pid, inicio: new Date(v.inicio).toISOString(), vivioS: Math.round((v.ultimo - v.inicio) / 1000), latidos: v.latidos, eventos: v.eventos,
    }));
    return { dir, procesos };
  } catch (e) {
    return { dir, error: errText(e) };
  }
}

export function memoryProbe() {
  const mu = process.memoryUsage();
  let meminfo: Record<string, number> | string = 'no disponible';
  try {
    const txt = fs.readFileSync('/proc/meminfo', 'utf8');
    meminfo = {};
    for (const k of ['MemTotal', 'MemFree', 'MemAvailable', 'Cached', 'SwapTotal', 'SwapFree']) {
      const m = new RegExp('^' + k + ':\\s+(\\d+)', 'm').exec(txt);
      if (m) (meminfo as any)[k + 'MB'] = Math.round(Number(m[1]) / 1024);
    }
  } catch { /* jaula */ }
  let webapp: unknown = 'no visible desde el servicio';
  try {
    const procs: { pid: string; comm: string; rssMB: number }[] = [];
    for (const pid of fs.readdirSync('/proc').filter((p) => /^\d+$/.test(p))) {
      try {
        const st = fs.readFileSync(`/proc/${pid}/status`, 'utf8');
        const name = (/^Name:\s+(.*)$/m.exec(st) || [])[1] || '';
        const rss = Number((/^VmRSS:\s+(\d+)/m.exec(st) || [])[1] || 0);
        if (/WebAppMgr|wam|node|chrom|webos/i.test(name) && rss > 0) procs.push({ pid, comm: name, rssMB: Math.round(rss / 1024) });
      } catch { /* sin permiso */ }
    }
    if (procs.length) webapp = procs.sort((a, b) => b.rssMB - a.rssMB).slice(0, 8);
  } catch { /* jaula */ }
  return {
    servicio: { rssMB: Math.round(mu.rss / 1048576), heapMB: Math.round(mu.heapUsed / 1048576), externoMB: Math.round((mu.external || 0) / 1048576) },
    sistema: { totalMB: Math.round(os.totalmem() / 1048576), libreMB: Math.round(os.freemem() / 1048576), cpus: os.cpus().length, cpu: (os.cpus()[0] || { model: '?' }).model, arch: process.arch, meminfo },
    procesos: webapp,
    uptimeS: Math.round(process.uptime()),
  };
}
