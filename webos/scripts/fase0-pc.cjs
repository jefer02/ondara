// Ejecuta el servicio de la fase 0 en el PC con el Node indicado (p. ej. 12.21.0, el de webOS 22) y llama a sus métodos.
// Uso: <node> scripts/fase0-pc.cjs [rápido]
const path = require('path');
const http = require('http');
const net = require('net');
const tls = require('tls');
require(path.join(__dirname, '../dist/fase0/service/service.js'));
const svc = global.__fakeService;
const quick = process.argv[2] === 'rapido';
const show = (name, r) => console.log(`[${process.version}] ${name}:`, JSON.stringify(r, (k, v) => (k === 'intentos' ? (Array.isArray(v) ? v.filter((x) => !x.ok).map((x) => x.client + ' ' + x.video + ' ' + (x.error || x.ranges) + (x.fexp ? ' fexp' : '')) : v) : v)).slice(0, 900));
function get(url, headers) {
  return new Promise((resolve) => {
    http.get(url, { headers: headers || {} }, (res) => { let n = 0; res.on('data', (c) => { n += c.length; }); res.on('end', () => resolve({ status: res.statusCode, bytes: n, acao: res.headers['access-control-allow-origin'] })); }).on('error', (e) => resolve({ error: e.code }));
  });
}
setInterval(() => console.log("... vivo"), 20000).unref();
(async () => {
  show('info', await svc.call('info'));
  show('cripto', await svc.call('cripto'));
  show('memoria', await svc.call('memoria'));
  show('tlsSalida', await svc.call('tlsSalida'));
  const res = await svc.call('resolver', { subscribe: true, videos: quick ? ['kJQP7kiw5Fk', 'JGwWNGJdvx8'] : undefined, clients: quick ? ['VISIONOS', 'IOS'] : undefined });
  show('resolver', res);
  const f = await svc.call('formatos', { video: 'kJQP7kiw5Fk', client: 'VISIONOS' });
  const a = (f.formats || []).filter((x) => x.audio && !x.video)[0];
  const v = (f.formats || []).filter((x) => x.video && !x.audio && /avc1/.test(x.mime))[0];
  show('formatos', { n: (f.formats || []).length, hls: !!f.hls, audio: a && a.mime, video: v && (v.mime + ' ' + v.height + 'p'), errorText: f.errorText });
  const ios = await svc.call('formatos', { video: 'kJQP7kiw5Fk', client: 'IOS' });
  show('formatos IOS', { n: (ios.formats || []).length, hls: !!ios.hls, errorText: ios.errorText });
  if (a && v) {
    const p = await svc.call('proxy', { urls: { a: a.url, v: v.url } });
    const base = `http://127.0.0.1:${p.port}/p/`;
    show('proxy audio 1 MiB', await get(base + p.tokens.a, { Range: 'bytes=0-1048575' }));
    show('proxy vídeo mitad', await get(base + p.tokens.v, { Range: `bytes=${Math.floor(v.contentLength / 2)}-${Math.floor(v.contentLength / 2) + 1048575}` }));
    show('proxy token falso', await get(base + '0123456789abcdef01234567'));
    show('proxy stats', await svc.call('proxyStats'));
  }
  const c = await svc.call('conectar');
  show('conectar', c);
  await new Promise((resolve) => { const s = net.connect(47810, '127.0.0.1', () => s.write('GET / HTTP/1.1\r\n\r\n')); let d = ''; s.on('data', (x) => { d += x; }); s.on('close', () => { show('TCP 47810', d.split('\r\n\r\n')[1]); resolve(); }); s.on('error', (e) => { show('TCP 47810', e.code); resolve(); }); });
  await new Promise((resolve) => { const s = tls.connect({ port: 47811, host: '127.0.0.1', rejectUnauthorized: false }, () => s.write('GET / HTTP/1.1\r\n\r\n')); let d = ''; s.on('data', (x) => { d += x; }); s.on('close', () => { show('TLS 47811', d.split('\r\n\r\n')[1]); resolve(); }); s.on('error', (e) => { show('TLS 47811', e.code); resolve(); }); });
  show('conexionEstado', await svc.call('conexionEstado'));
  show('vida', await svc.call('vida', { keepAlive: true }));
  show('vidaLeer', await svc.call('vidaLeer'));
  process.exit(0);
})().catch((e) => { console.log('FALLO', e && e.stack); process.exit(1); });
