// Comprueba desde el PC que el servicio de la TV acepta conexiones de la red local (como lo haría el teléfono).
// Uso: npm run fase0:conectar -- 192.168.1.50
import net from 'node:net';
import tls from 'node:tls';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const ip = process.argv[2];
if (!ip || !/^\d+\.\d+\.\d+\.\d+$/.test(ip)) { console.error('Uso: npm run fase0:conectar -- <IP de la TV>'); process.exit(2); }

const ask = (connect) => new Promise((resolve) => {
  const t0 = Date.now();
  const s = connect();
  let data = '';
  s.setTimeout(5000, () => { s.destroy(); resolve({ ok: false, error: 'tiempo agotado' }); });
  s.on('data', (d) => { data += d; });
  s.on('error', (e) => resolve({ ok: false, error: e.code || e.message }));
  s.on('close', () => { const body = data.split('\r\n\r\n')[1]; if (body) resolve({ ok: true, ms: Date.now() - t0, body }); else resolve({ ok: false, error: 'sin respuesta' }); });
});

const plain = await ask(() => { const s = net.connect(47810, ip, () => s.write('GET /fase0 HTTP/1.1\r\nHost: tv\r\n\r\n')); return s; });
console.log(plain.ok ? `✔ TCP 47810: ${plain.body} (${plain.ms} ms)` : `✖ TCP 47810: ${plain.error}`);
const secure = await ask(() => { const s = tls.connect({ host: ip, port: 47811, rejectUnauthorized: false }, () => s.write('GET /fase0 HTTP/1.1\r\nHost: tv\r\n\r\n')); return s; });
console.log(secure.ok ? `✔ TLS 47811: ${secure.body} (${secure.ms} ms)` : `✖ TLS 47811: ${secure.error}`);

const mdns = require('multicast-dns')();
const found = new Set();
mdns.on('response', (r) => {
  for (const a of r.answers.concat(r.additionals || [])) {
    if (a.type === 'SRV' && /_ondarafase0\._tcp\.local$/.test(a.name)) found.add(`${a.name} → ${a.data.target}:${a.data.port}`);
  }
});
for (let i = 0; i < 3; i++) { mdns.query({ questions: [{ name: '_ondarafase0._tcp.local', type: 'PTR' }] }); await new Promise((r) => setTimeout(r, 1500)); }
mdns.destroy();
console.log(found.size ? `✔ mDNS: ${[...found].join(', ')}` : '✖ mDNS: la TV no respondió a _ondarafase0._tcp (se puede seguir con la IP del QR)');
console.log('\nAhora pulsa «Comprobar conexiones entrantes» en la TV.');
