// App de pruebas de la fase 0 de Ondara TV para LG. Mide en el televisor real lo que decide la arquitectura.
import { isWebOS, luna, svc } from './luna';
import { codecMatrix, mseTest, playFor, rafTest } from './media';
import { checkVectors } from '../../shared/connect/vectors';

declare const __PC_URL__: string;
declare const __BUILD__: string;

const VERSION = '0.0.1';
const STORE = 'ondara.fase0';
const VIDEO_SONG = 'kJQP7kiw5Fk';
const MEMORY_SONGS = ['kJQP7kiw5Fk', 'JGwWNGJdvx8', 'fJ9rUzIMcZQ', '60ItHLz5WEA', 'OPf0YbXqDm0', 'RgKAFK5djSk'];

type Status = 'ok' | 'falla' | 'info' | 'pendiente';
interface Entry { id: string; title: string; status: Status; summary: string; data?: unknown; t: number }
interface Report {
  version: string; build: string; pageLoads: number; entries: Record<string, Entry>; life: string[];
  memory: { t: number; app?: unknown; service?: unknown; playing?: string }[]; keys: string[];
}

const $ = <T extends HTMLElement = HTMLElement>(sel: string) => document.querySelector(sel) as T;
const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

function load(): Report {
  try {
    const r = JSON.parse(localStorage.getItem(STORE) || '');
    if (r && r.version) return r;
  } catch { /* nuevo */ }
  return { version: VERSION, build: __BUILD__, pageLoads: 0, entries: {}, life: [], memory: [], keys: [] };
}
const report = load();
report.pageLoads++;
report.build = __BUILD__;
const save = () => { try { localStorage.setItem(STORE, JSON.stringify(report)); } catch { /* lleno */ } };

function stripUrls(v: unknown): unknown {
  return JSON.parse(JSON.stringify(v === undefined ? null : v, (_k, x) => (typeof x === 'string' ? x.replace(/https?:\/\/\S+/g, '<enlace>') : x)));
}

function set(id: string, title: string, status: Status, summary: string, data?: unknown) {
  report.entries[id] = { id, title, status, summary, data: stripUrls(data), t: Date.now() };
  save();
  render();
}

function lifeLog(ev: string) {
  const line = `${new Date().toTimeString().slice(0, 8)} ${ev}`;
  report.life.push(line);
  if (report.life.length > 200) report.life.shift();
  save();
  renderLife();
}

// ---------------- Interfaz ----------------
const ICON: Record<Status, string> = { ok: '✔', falla: '✖', info: '•', pendiente: '…' };

function render() {
  const list = $('#results');
  const items = Object.values(report.entries).sort((a, b) => a.t - b.t);
  list.innerHTML = '';
  for (const e of items) {
    const row = document.createElement('div');
    row.className = 'row ' + e.status;
    const icon = document.createElement('span'); icon.className = 'icon'; icon.textContent = ICON[e.status];
    const title = document.createElement('span'); title.className = 'title'; title.textContent = e.title;
    const sum = document.createElement('div'); sum.className = 'summary'; sum.textContent = e.summary;
    row.appendChild(icon); row.appendChild(title); row.appendChild(sum);
    list.appendChild(row);
  }
  list.scrollTop = list.scrollHeight;
}

function renderLife() {
  $('#life').textContent = report.life.slice(-6).join('\n');
}

function status(text: string) { $('#status').textContent = text; }

let busy = false;
async function run(label: string, fn: () => Promise<void>) {
  if (busy) { status('Espera: hay una prueba en curso'); return; }
  busy = true;
  document.body.classList.add('busy');
  status(label + '…');
  try { await fn(); status(label + ': terminado'); } catch (e: any) { status(label + ': ' + (e && e.message ? e.message : e)); }
  busy = false;
  document.body.classList.remove('busy');
}

// ---------------- Pruebas ----------------
async function deviceInfo() {
  const ua = navigator.userAgent;
  const chrome = (/Chrome\/(\d+)/.exec(ua) || [])[1];
  let sys: any = null;
  try {
    sys = await luna('luna://com.webos.service.tv.systemproperty/getSystemInfo', { keys: ['modelName', 'firmwareVersion', 'UHD', 'sdkVersion', 'boardType'] }, undefined, 8000);
  } catch (e: any) { sys = { error: e.message }; }
  const perf: any = (performance as any).memory;
  const data = {
    userAgent: ua, chromium: chrome, webOS: sys && sys.sdkVersion, modelo: sys && sys.modelName, firmware: sys && sys.firmwareVersion, uhd: sys && sys.UHD,
    pantalla: `${window.innerWidth}x${window.innerHeight} @${window.devicePixelRatio}`, screen: `${screen.width}x${screen.height}`,
    deviceMemoryGB: (navigator as any).deviceMemory, nucleos: navigator.hardwareConcurrency,
    heapLimiteMB: perf ? Math.round(perf.jsHeapSizeLimit / 1048576) : undefined,
    webOSSystem: typeof (window as any).webOSSystem, PalmSystem: typeof (window as any).PalmSystem,
    idioma: navigator.language, cargasDePagina: report.pageLoads,
  };
  set('dispositivo', 'Televisor', 'info', `${data.modelo || '?'} · webOS ${data.webOS || '?'} · Chromium ${chrome || '?'} · ${data.pantalla} · ${data.deviceMemoryGB || '?'} GB · ${data.nucleos || '?'} núcleos`, data);
}

async function serviceInfo() {
  try {
    const t0 = Date.now();
    const r = await svc('info');
    set('servicio', 'Servicio JS', 'ok', `Node ${r.node} · arrancó en ${Date.now() - t0} ms · registro de vida: ${r.dirVida ? 'sí' : 'no'}`, r);
  } catch (e: any) {
    set('servicio', 'Servicio JS', 'falla', e.message);
    throw e;
  }
}

async function cryptoTests() {
  try {
    const r = await svc('cripto');
    set('cripto-servicio', 'Cifrado en el servicio', r.ok ? 'ok' : 'falla', `vectores ${r.cuadran}/${r.total} en ${r.ms} ms${r.fallan.length ? ' · fallan: ' + r.fallan.join(', ') : ''}`, r);
  } catch (e: any) { set('cripto-servicio', 'Cifrado en el servicio', 'falla', e.message); }
  try {
    const subtle = window.crypto && window.crypto.subtle;
    if (!subtle) throw new Error('sin crypto.subtle (¿contexto no seguro?)');
    const t0 = performance.now();
    const seal = async (key: Uint8Array, nonce: Uint8Array, aad: Uint8Array, plain: Uint8Array) => {
      const k = await subtle.importKey('raw', new Uint8Array(key), 'AES-GCM', false, ['encrypt']);
      return new Uint8Array(await subtle.encrypt({ name: 'AES-GCM', iv: new Uint8Array(nonce), additionalData: new Uint8Array(aad) }, k, new Uint8Array(plain)));
    };
    const r = await checkVectors(seal);
    const bad = r.filter((x) => !x.ok);
    set('cripto-app', 'Cifrado en la app (Web Crypto)', bad.length ? 'falla' : 'ok', `vectores ${r.length - bad.length}/${r.length} en ${Math.round(performance.now() - t0)} ms`, { fallan: bad.map((b) => b.name) });
  } catch (e: any) { set('cripto-app', 'Cifrado en la app (Web Crypto)', 'falla', e.message); }
}

async function codecs() {
  const r = await codecMatrix();
  const yes = r.filas.filter((f: any) => f.mse === true).map((f: any) => f.codec);
  set('codecs', 'Códecs (MSE)', 'info', `MSE admite: ${yes.join(', ') || 'nada'} · HLS nativo: ${r.hls}`, r);
}

async function resolver() {
  set('resolver', 'Resolver en la TV (youtubei.js)', 'pendiente', 'en curso…');
  const r = await svc('resolver', { retries: 3 }, (p) => status(`Resolviendo ${p.hecho}/${p.total} · ${p.ultimo}`));
  const lines = r.porCliente.map((c: any) => `${c.client} ${c.bienConReintentos}/${c.total} (al 1.º ${c.bienAlPrimerIntento}, ${c.medianaResolverMs} ms)`);
  const best = r.porCliente.slice().sort((a: any, b: any) => b.bienConReintentos - a.bienConReintentos)[0];
  const okAll = best && best.bienConReintentos === best.total;
  set('resolver', 'Resolver en la TV (youtubei.js)', okAll ? 'ok' : 'falla', `${lines.join(' · ')} · búsqueda YTM: ${r.busquedaMusica.ok ? r.busquedaMusica.canciones + ' canciones' : r.busquedaMusica.error}`, r);
}

async function formats(video: string, client: string) {
  return svc('formatos', { video, client });
}

async function corsFromApp() {
  const out: any = {};
  try {
    const r = await fetch('https://music.youtube.com/youtubei/v1/search?prettyPrint=false', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ context: { client: { clientName: 'WEB_REMIX', clientVersion: '1.20241211.01.00', hl: 'es' } }, query: 'Shakira' }),
    });
    out.innertube = `HTTP ${r.status}`;
  } catch (e: any) { out.innertube = 'bloqueado: ' + e.message; }
  try {
    const f = await formats(VIDEO_SONG, 'VISIONOS');
    const a = f.formats.find((x: any) => x.audio && !x.video);
    const r = await fetch(a.url, { headers: { Range: 'bytes=0-1023' } });
    out.googlevideo = `HTTP ${r.status}`;
  } catch (e: any) { out.googlevideo = 'bloqueado: ' + e.message; }
  const free = !/bloqueado/.test(out.innertube + out.googlevideo);
  set('cors', 'Red desde la app (CORS)', 'info', `InnerTube: ${out.innertube} · googlevideo: ${out.googlevideo}${free ? ' · la app podría resolver sin servicio' : ' · hace falta el servicio'}`, out);
}

async function audioTests() {
  const f = await formats(VIDEO_SONG, 'VISIONOS');
  const audio = f.formats.filter((x: any) => x.audio && !x.video);
  const pick = (re: RegExp) => audio.filter((x: any) => re.test(x.mime)).sort((a: any, b: any) => b.bitrate - a.bitrate)[0];
  for (const [id, label, fmt] of [['audio-opus', 'Audio Opus/webm directo', pick(/webm/)], ['audio-aac', 'Audio AAC/m4a directo', pick(/mp4/)]] as const) {
    if (!fmt) { set(id, label, 'falla', 'sin formato'); continue; }
    status(label + '…');
    const r = await playFor('audio', fmt.url, 8);
    set(id, label, r.ok ? 'ok' : 'falla', r.ok ? `arranque ${r.arranqueMs} ms · avanzó ${r.avanceS}/${r.relojS} s · esperas ${r.esperas}` : `${r.error}`, { itag: fmt.itag, ...r });
  }
}

async function videoTests() {
  const holder = $('#stage');
  // Progresivo 360p (itag 18): la referencia más simple.
  try {
    const f = await formats(VIDEO_SONG, 'VISIONOS');
    const prog = f.formats.find((x: any) => x.audio && x.video);
    if (prog) {
      status('Vídeo progresivo…');
      const r = await playFor('video', prog.url, 8, holder);
      set('video-progresivo', 'Vídeo progresivo (360p, audio incluido)', r.ok ? 'ok' : 'falla', r.ok ? `${r.resolucion} · arranque ${r.arranqueMs} ms · perdidos ${r.perdidos}/${r.fotogramas}` : r.error, { itag: prog.itag, ...r });
    } else set('video-progresivo', 'Vídeo progresivo (360p, audio incluido)', 'info', 'YouTube no lo ofreció para este vídeo');
  } catch (e: any) { set('video-progresivo', 'Vídeo progresivo (360p, audio incluido)', 'falla', e.message); }
  // HLS (cliente IOS): el motor del televisor une audio y vídeo sin MSE.
  try {
    let f = await formats(VIDEO_SONG, 'VISIONOS');
    if (!f.hls) f = await formats(VIDEO_SONG, 'IOS');
    if (!f.hls) throw new Error('ni VISIONOS ni IOS devolvieron HLS');
    status('Vídeo HLS…');
    const r = await playFor('video', f.hls, 15, holder);
    set('video-hls', 'Vídeo HLS nativo', r.ok ? 'ok' : 'falla', r.ok ? `${r.resolucion} · arranque ${r.arranqueMs} ms · esperas ${r.esperas} · perdidos ${r.perdidos}/${r.fotogramas}` : r.error, r);
  } catch (e: any) { set('video-hls', 'Vídeo HLS nativo', 'falla', e.message); }
  // MSE: pistas separadas por el proxy del servicio. Se elige el códec por capacidad, no por modelo.
  for (const family of ['mp4', 'webm'] as const) {
    const id = 'video-mse-' + family;
    const label = family === 'mp4' ? 'MSE H.264 + AAC (proxy local)' : 'MSE VP9 + Opus (proxy local)';
    try {
      const r = await mseFamily(family, 20);
      set(id, label, r.ok ? 'ok' : 'falla', r.ok
        ? `${r.resolucion} · arranque ${r.arranqueMs} ms · esperas ${r.esperas} · perdidos ${r.perdidos}/${r.fotogramas} · proxy ${r.proxyMBs} MB/s`
        : String(r.error), r);
    } catch (e: any) { set(id, label, 'falla', e.message); }
  }
}

async function mseFamily(family: 'mp4' | 'webm', seconds: number, maxHeight = 1080) {
  const MS = (window as any).MediaSource;
  const f = await formats(VIDEO_SONG, 'VISIONOS');
  const vids = f.formats.filter((x: any) => x.video && !x.audio && x.mime.indexOf('video/' + family) === 0 && x.height <= maxHeight && (family === 'webm' ? /vp0?9/.test(x.mime) : /avc1/.test(x.mime)))
    .filter((x: any) => MS && MS.isTypeSupported(x.mime))
    .sort((a: any, b: any) => b.height - a.height || b.bitrate - a.bitrate);
  const auds = f.formats.filter((x: any) => x.audio && !x.video && x.mime.indexOf('audio/' + family) === 0 && MS && MS.isTypeSupported(x.mime))
    .sort((a: any, b: any) => b.bitrate - a.bitrate);
  const v = vids[0];
  const a = auds[0];
  if (!v || !a) return { ok: false, error: 'MSE no admite esta familia en este televisor' };
  const p = await svc('proxy', { urls: { v: v.url, a: a.url } });
  const base = `http://127.0.0.1:${p.port}/p/`;
  status(`MSE ${family} ${v.height}p…`);
  const r = await mseTest({
    videoUrl: base + p.tokens.v, videoType: v.mime, videoLength: v.contentLength,
    audioUrl: base + p.tokens.a, audioType: a.mime, audioLength: a.contentLength,
    seconds, holder: $('#stage'), onTick: status,
  });
  return { itagVideo: v.itag, itagAudio: a.itag, alto: v.height, ...r };
}

async function connectTests() {
  try {
    const r = await svc('conectar');
    const okTcp = /escuchando/.test(r.tcp || '');
    set('conexion', 'Servidor para el teléfono', okTcp ? 'ok' : 'falla',
      `TCP: ${r.tcp} · TLS: ${r.tls} · mDNS: ${r.mdns} · IP: ${r.ips.join(', ')} → en el PC: npm run fase0:conectar -- ${r.ips[0] || '<ip>'}`, r);
  } catch (e: any) { set('conexion', 'Servidor para el teléfono', 'falla', e.message); }
  try {
    const r = await svc('tlsSalida');
    set('tls-salida', 'TLS saliente (servicio)', r.ok ? 'ok' : 'falla', r.ok ? `${r.protocolo} · ${r.ms} ms` : r.error, r);
  } catch (e: any) { set('tls-salida', 'TLS saliente (servicio)', 'falla', e.message); }
}

async function connectCheck() {
  const r = await svc('conexionEstado');
  const lan = r.conexiones.filter((c: any) => c.origen === 'red local');
  set('conexion-entrante', 'Conexiones entrantes desde la red', lan.length ? 'ok' : 'falla',
    lan.length ? `${lan.length} conexiones (${lan.filter((c: any) => c.tls).length} por TLS)` : 'ninguna todavía: ejecuta npm run fase0:conectar en el PC y vuelve a pulsar', r);
}

async function volumeRead() {
  const out: any = {};
  for (const uri of ['luna://com.webos.audio/getVolume', 'luna://com.webos.service.audio/master/getVolume']) {
    try { out[uri] = stripUrls(await luna(uri, {}, undefined, 5000)); } catch (e: any) { out[uri] = 'error: ' + e.message; }
  }
  const readable = Object.values(out).some((v: any) => typeof v === 'object');
  set('volumen-leer', 'Volumen: leer', readable ? 'ok' : 'falla', Object.keys(out).map((k) => `${k.replace('luna://', '')}: ${typeof out[k] === 'object' ? JSON.stringify(out[k]).slice(0, 80) : out[k]}`).join(' · '), out);
}

async function volumeChange() {
  const out: any = {};
  for (const svcUri of ['luna://com.webos.audio', 'luna://com.webos.service.audio/master']) {
    try {
      out[svcUri + ' subir'] = stripUrls(await luna(svcUri + '/volumeUp', {}, undefined, 5000));
      await sleep(1200);
      out[svcUri + ' bajar'] = stripUrls(await luna(svcUri + '/volumeDown', {}, undefined, 5000));
    } catch (e: any) { out[svcUri] = 'error: ' + e.message; }
    await sleep(800);
  }
  const worked = Object.keys(out).filter((k) => typeof out[k] === 'object' && out[k].returnValue !== false);
  set('volumen-cambiar', 'Volumen: subir y bajar 1', worked.length ? 'ok' : 'falla', worked.length ? `responden: ${worked.join(', ')} (¿se vio el indicador de volumen?)` : JSON.stringify(out).slice(0, 200), out);
}

async function rendering() {
  const r = await rafTest($('#stage'));
  set('animacion', 'Animación (requestAnimationFrame, 3 s)', r.tironesPct < 5 ? 'ok' : 'falla', `${r.fps} fps · p95 ${r.p95ms} ms · tirones ${r.tironesPct} %`, r);
}

async function memorySnapshot(label = 'memoria') {
  const perf: any = (performance as any).memory;
  const app = perf ? { usadoMB: Math.round(perf.usedJSHeapSize / 1048576), totalMB: Math.round(perf.totalJSHeapSize / 1048576) } : 'sin performance.memory';
  let service: any;
  try { service = stripUrls(await svc('memoria')); } catch (e: any) { service = 'error: ' + e.message; }
  set(label, 'Memoria (instante)', 'info', `app JS ${typeof app === 'object' ? app.usadoMB + ' MB' : app} · servicio ${service.servicio ? service.servicio.rssMB + ' MB RSS' : service} · sistema libre ${service.sistema ? service.sistema.libreMB + '/' + service.sistema.totalMB + ' MB' : '?'}`, { app, service });
  return { app, service };
}

async function runAll() {
  await deviceInfo();
  await serviceInfo();
  await cryptoTests();
  await codecs();
  await corsFromApp();
  await resolver();
  await audioTests();
  await videoTests();
  await connectTests();
  await volumeRead();
  await rendering();
  await memorySnapshot();
  await sendReport(true);
}

// ---------------- Vida de la app ----------------
let lifeAudio: HTMLAudioElement | null = null;
let hiddenAt = 0;
let hiddenAudioT = 0;

async function lifeStart(keepAlive: boolean) {
  const f = await formats(VIDEO_SONG, 'VISIONOS');
  const a = f.formats.filter((x: any) => x.audio && !x.video).sort((x: any, y: any) => y.bitrate - x.bitrate)[0];
  if (lifeAudio) { lifeAudio.pause(); lifeAudio.removeAttribute('src'); lifeAudio.load(); }
  lifeAudio = new Audio();
  lifeAudio.src = a.url;
  lifeAudio.loop = true;
  await lifeAudio.play().catch(() => undefined);
  const r = await svc('vida', { keepAlive });
  lifeLog(`música sonando · servicio keepAlive=${r.keepAlive}`);
  set('vida', 'Vida de la app', 'pendiente', 'Pulsa Inicio, espera 1 min y vuelve a abrir la app. Luego prueba cambiar de entrada y apagar con el mando.');
}

function onVisibility() {
  if (document.hidden) {
    hiddenAt = Date.now();
    hiddenAudioT = lifeAudio ? lifeAudio.currentTime : 0;
    lifeLog(`oculta · audio ${lifeAudio ? (lifeAudio.paused ? 'en pausa' : 'sonando') + ' t=' + hiddenAudioT.toFixed(1) : 'sin audio'}`);
  } else {
    const away = hiddenAt ? (Date.now() - hiddenAt) / 1000 : 0;
    const adv = lifeAudio ? lifeAudio.currentTime - hiddenAudioT : 0;
    lifeLog(`visible tras ${away.toFixed(0)} s · audio ${lifeAudio ? (lifeAudio.paused ? 'en pausa' : 'sonando') + ', avanzó ' + adv.toFixed(0) + ' s' : 'sin audio'}`);
    if (lifeAudio && away > 5) {
      const kept = adv > away * 0.8;
      set('vida-segundo-plano', 'Música con la app oculta', kept ? 'ok' : 'falla',
        kept ? `siguió sonando ${adv.toFixed(0)} de ${away.toFixed(0)} s` : `se detuvo: avanzó ${adv.toFixed(0)} de ${away.toFixed(0)} s`, { fueraS: away, avanceS: adv });
    }
    svc('vidaLeer').then((r) => set('vida-servicio', 'Vida del servicio', 'info', (r.procesos || []).slice(-3).map((p: any) => `pid ${p.pid}: vivió ${p.vivioS} s`).join(' · ') || 'sin registro', r)).catch(() => undefined);
  }
}

// ---------------- Memoria 30 min ----------------
let soakStop = false;
async function soak(minutes: number) {
  soakStop = false;
  report.memory = [];
  const t0 = Date.now();
  let i = 0;
  set('memoria-30', `Memoria ${minutes} min`, 'pendiente', 'en curso: canciones de 60 s y, cada tercera, vídeo HLS');
  while (!soakStop && Date.now() - t0 < minutes * 60000) {
    const id = MEMORY_SONGS[i % MEMORY_SONGS.length];
    const useVideo = i % 3 === 2;
    try {
      const sample = async (playing: string) => {
        const m = await memorySnapshotSilent();
        report.memory.push({ t: Math.round((Date.now() - t0) / 1000), ...m, playing });
        save();
        const last = report.memory[report.memory.length - 1] as any;
        status(`Memoria · ${Math.round((Date.now() - t0) / 60000)} min · app ${last.app && last.app.usadoMB} MB · servicio ${last.service && last.service.servicio ? last.service.servicio.rssMB : '?'} MB`);
      };
      if (useVideo) {
        let f = await formats(id, 'VISIONOS');
        if (!f.hls) f = await formats(id, 'IOS');
        const p = playFor('video', f.hls, 55, $('#stage'));
        await sleep(25000); await sample('vídeo HLS ' + id);
        await p;
      } else {
        const f = await formats(id, 'VISIONOS');
        const a = f.formats.filter((x: any) => x.audio && !x.video).sort((x: any, y: any) => y.bitrate - x.bitrate)[0];
        const p = playFor('audio', a.url, 55);
        await sleep(25000); await sample('audio ' + id);
        await p;
      }
      await sample('entre pistas');
    } catch (e: any) {
      report.memory.push({ t: Math.round((Date.now() - t0) / 1000), playing: 'error: ' + String(e.message).slice(0, 80) });
    }
    i++;
  }
  const apps = report.memory.map((m: any) => m.app && m.app.usadoMB).filter((x: any) => typeof x === 'number');
  const svcs = report.memory.map((m: any) => m.service && m.service.servicio && m.service.servicio.rssMB).filter((x: any) => typeof x === 'number');
  const span = (a: number[]) => (a.length ? `${a[0]} → ${a[a.length - 1]} MB (máx ${Math.max(...a)})` : '?');
  set('memoria-30', `Memoria ${minutes} min`, 'info', `app JS ${span(apps)} · servicio ${span(svcs)} · ${i} pistas`, { muestras: report.memory.length });
  await sendReport(true);
}

async function memorySnapshotSilent() {
  const perf: any = (performance as any).memory;
  const app = perf ? { usadoMB: Math.round(perf.usedJSHeapSize / 1048576), totalMB: Math.round(perf.totalJSHeapSize / 1048576) } : undefined;
  let service: any;
  try { service = stripUrls(await svc('memoria')); } catch { service = undefined; }
  return { app, service };
}

// ---------------- Informe ----------------
async function sendReport(quiet = false) {
  const body = stripUrls({ ...report, enviado: new Date().toISOString() });
  try {
    const r = await fetch(__PC_URL__, { method: 'POST', headers: { 'Content-Type': 'text/plain' }, body: JSON.stringify(body) });
    if (!r.ok) throw new Error('HTTP ' + r.status);
    if (!quiet) status('Informe enviado al PC');
    return;
  } catch (e) {
    try {
      await svc('enviarInforme', { destino: __PC_URL__, informe: body });
      if (!quiet) status('Informe enviado al PC (por el servicio)');
    } catch (e2: any) {
      status(`No se pudo enviar a ${__PC_URL__}: ¿está npm run fase0:recibir en marcha? (${e2.message})`);
    }
  }
}

// ---------------- Mando y foco ----------------
const ACTIONS: { label: string; act: () => void }[] = [
  { label: 'Ejecutar todo', act: () => run('Pruebas automáticas', runAll) },
  { label: 'Comprobar conexiones entrantes', act: () => run('Conexiones', connectCheck) },
  { label: 'Vida: empezar (servicio con keepAlive)', act: () => run('Vida', () => lifeStart(true)) },
  { label: 'Vida: empezar (servicio sin keepAlive)', act: () => run('Vida', () => lifeStart(false)) },
  { label: 'Volumen: subir y bajar 1', act: () => run('Volumen', volumeChange) },
  { label: 'Memoria 30 min', act: () => run('Memoria', () => soak(30)) },
  { label: 'Sincronía A/V: ver 60 s en MSE', act: () => run('Sincronía', async () => { const r = await mseFamily('mp4', 60); set('sincronia', 'Sincronía A/V (mirar)', 'info', `${r.resolucion || ''} ${r.ok ? 'reprodujo 60 s' : r.error} · anota si labios y sonido van juntos`, r); }) },
  { label: 'Enviar informe al PC', act: () => run('Informe', () => sendReport(false)) },
  { label: 'Parar memoria / borrar resultados', act: () => { if (busy) { soakStop = true; status('Se detendrá al acabar la pista'); return; } report.entries = {}; report.life = []; report.memory = []; save(); render(); renderLife(); } },
];

let focus = 0;
function buildMenu() {
  const menu = $('#menu');
  ACTIONS.forEach((a, i) => {
    const b = document.createElement('button');
    b.textContent = a.label;
    b.addEventListener('click', () => { focus = i; paintFocus(); a.act(); });
    b.addEventListener('mouseenter', () => { focus = i; paintFocus(); });
    menu.appendChild(b);
  });
  paintFocus();
}
function paintFocus() {
  const buttons = document.querySelectorAll('#menu button');
  buttons.forEach((b, i) => b.classList.toggle('focused', i === focus));
  (buttons[focus] as HTMLElement).focus();
}

const KEY_NAMES: Record<number, string> = { 13: 'OK', 37: '←', 38: '↑', 39: '→', 40: '↓', 461: 'Atrás', 415: 'Reproducir', 19: 'Pausa', 413: 'Detener', 412: 'Retroceder', 417: 'Adelantar', 403: 'Rojo', 404: 'Verde', 405: 'Amarillo', 406: 'Azul' };
let lastBack = 0;
function onKey(e: KeyboardEvent) {
  const name = KEY_NAMES[e.keyCode] || e.key || String(e.keyCode);
  report.keys.push(`${e.keyCode} ${name}`);
  if (report.keys.length > 40) report.keys.shift();
  $('#keys').textContent = 'Teclas: ' + report.keys.slice(-8).join(' · ');
  if (e.keyCode === 38) { focus = (focus + ACTIONS.length - 1) % ACTIONS.length; paintFocus(); e.preventDefault(); }
  else if (e.keyCode === 40) { focus = (focus + 1) % ACTIONS.length; paintFocus(); e.preventDefault(); }
  else if (e.keyCode === 13) { ACTIONS[focus].act(); e.preventDefault(); }
  else if (e.keyCode === 461) {
    e.preventDefault();
    if (Date.now() - lastBack < 2000) {
      lifeLog('Atrás dos veces: platformBack');
      const ps = (window as any).webOSSystem || (window as any).PalmSystem;
      if (ps && ps.platformBack) ps.platformBack(); else window.close();
    } else { lastBack = Date.now(); status('Pulsa Atrás otra vez para salir (norma de LG)'); }
  }
}

function init() {
  $('#pc').textContent = `Informe → ${__PC_URL__} · versión ${VERSION} (${__BUILD__})`;
  if (!isWebOS()) status('Aviso: no parece un televisor webOS; las pruebas del servicio fallarán.');
  buildMenu();
  render();
  renderLife();
  document.addEventListener('keydown', onKey);
  document.addEventListener('visibilitychange', onVisibility);
  document.addEventListener('webOSRelaunch', () => lifeLog('webOSRelaunch'));
  document.addEventListener('webOSLaunch', () => lifeLog('webOSLaunch'));
  document.addEventListener('cursorStateChange', (e: any) => { $('#pointer').textContent = 'Puntero: ' + (e.detail && e.detail.visibility ? 'visible' : 'oculto'); });
  document.addEventListener('keyboardStateChange', (e: any) => lifeLog('teclado ' + (e.detail && e.detail.visibility ? 'visible' : 'oculto')));
  document.addEventListener('securitypolicyviolation', (e: any) => set('csp-' + Date.now(), 'CSP bloqueó algo', 'falla', `${e.violatedDirective} ${String(e.blockedURI).slice(0, 40)}`));
  window.addEventListener('pagehide', () => lifeLog('pagehide'));
  lifeLog(`carga de página n.º ${report.pageLoads}`);
}

init();
