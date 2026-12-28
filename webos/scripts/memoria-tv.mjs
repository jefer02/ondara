// Muestra la memoria real de los procesos de la TV cada 30 s mediante ares-novacom (modo desarrollador).
// Uso: npm run fase0:memoria-tv -- <nombre del dispositivo en ares-setup-device>   (Ctrl+C para parar)
import { execFileSync } from 'node:child_process';
import { appendFileSync, mkdirSync } from 'node:fs';

const device = process.argv[2] || 'tv';
const dir = new URL('../fase0-resultados/', import.meta.url).pathname;
mkdirSync(dir, { recursive: true });
const file = `${dir}memoria-tv-${new Date().toISOString().replace(/[:.]/g, '-')}.log`;
const cmd = "grep -E 'MemTotal|MemAvailable' /proc/meminfo; ps -eo rss,comm 2>/dev/null | sort -rn | head -12";
for (;;) {
  let out;
  try { out = execFileSync('npx', ['ares-novacom', '--device', device, '--run', cmd], { encoding: 'utf8', timeout: 20000 }); }
  catch (e) { out = 'ERROR ' + String(e.message).split('\n')[0]; }
  const stamp = new Date().toISOString().slice(11, 19);
  console.log(`--- ${stamp}\n${out.trim()}`);
  appendFileSync(file, `--- ${stamp}\n${out}\n`);
  await new Promise((r) => setTimeout(r, 30000));
}
