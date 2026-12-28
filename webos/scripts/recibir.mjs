// Recibe el informe de la app de pruebas en el PC: escucha en 0.0.0.0:8787 y guarda cada envío en fase0-resultados/.
// Uso: npm run fase0:recibir  (déjalo abierto mientras pruebas en la TV)
import http from 'node:http';
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const dir = new URL('../fase0-resultados/', import.meta.url).pathname;
mkdirSync(dir, { recursive: true });
const PORT = Number(process.env.PORT || 8787);
const isLocal = (a = '') => /^(::ffff:)?(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|127\.)/.test(a) || a === '::1';

http.createServer((req, res) => {
  res.setHeader('Access-Control-Allow-Origin', '*');
  res.setHeader('Access-Control-Allow-Headers', 'Content-Type');
  if (req.method === 'OPTIONS') { res.writeHead(204); res.end(); return; }
  if (!isLocal(req.socket.remoteAddress) || req.method !== 'POST' || req.url !== '/informe') { res.writeHead(404); res.end(); return; }
  let body = '';
  req.on('data', (c) => { body += c; if (body.length > 5e6) req.destroy(); });
  req.on('end', () => {
    let data;
    try { data = JSON.parse(body); } catch { res.writeHead(400); res.end(); return; }
    // Por si acaso: ningún enlace firmado se guarda en disco.
    const clean = JSON.stringify(data, (_k, v) => (typeof v === 'string' ? v.replace(/https?:\/\/\S+/g, '<enlace>') : v), 2);
    const file = join(dir, `informe-${new Date().toISOString().replace(/[:.]/g, '-')}.json`);
    writeFileSync(file, clean);
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end('{"ok":true}');
    const entries = Object.values(data.entries || {});
    console.log(`\n=== Informe de ${req.socket.remoteAddress} (${entries.length} pruebas) → ${file}`);
    for (const e of entries) console.log(`${e.status === 'ok' ? '✔' : e.status === 'falla' ? '✖' : '•'} ${e.title}: ${e.summary}`);
  });
}).listen(PORT, '0.0.0.0', () => console.log(`Esperando informes en el puerto ${PORT} (Ctrl+C para salir)…`));
