// Construye la app de pruebas de la fase 0 (dist/fase0/app y dist/fase0/service) lista para ares-package.
// FASE0_PC=http://IP:8787/informe fija adónde manda el informe; si no, se usa la primera IPv4 privada de este PC.
import { build } from 'esbuild';
import { cpSync, mkdirSync, readFileSync, rmSync, writeFileSync, existsSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { networkInterfaces } from 'node:os';
import { join } from 'node:path';

const root = new URL('..', import.meta.url).pathname;
const repo = join(root, '..');
const out = join(root, 'dist/fase0');
const APP_ID = 'app.ondara.lg.fase0';
const VERSION = '0.0.1';

function pcUrl() {
  if (process.env.FASE0_PC) return process.env.FASE0_PC;
  for (const list of Object.values(networkInterfaces())) {
    for (const a of list || []) {
      if (a.family === 'IPv4' && !a.internal && /^(192\.168|10)\./.test(a.address)) return `http://${a.address}:8787/informe`;
    }
  }
  return 'http://192.168.1.2:8787/informe';
}

const PC = pcUrl();
const d = new Date();
const BUILD = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')} ${d.toTimeString().slice(0, 5)}`;
rmSync(out, { recursive: true, force: true });
mkdirSync(join(out, 'app/fonts'), { recursive: true });
mkdirSync(join(out, 'service'), { recursive: true });

// ---- App ----
const appResult = await build({
  entryPoints: [join(root, 'fase0/app/main.ts')],
  bundle: true, minify: true, format: 'iife', target: 'chrome68', outfile: join(out, 'app/main.js'),
  define: { __PC_URL__: JSON.stringify(PC), __BUILD__: JSON.stringify(BUILD) }, legalComments: 'eof', metafile: true, logLevel: 'warning',
});
const pcOrigin = new URL(PC).origin;
const csp = [
  "default-src 'none'",
  "script-src 'self' file:",
  "style-src 'self' file:",
  "font-src 'self' file:",
  "img-src 'self' file: data:",
  `connect-src http://127.0.0.1:47812 ${pcOrigin} https://music.youtube.com https://*.googlevideo.com`,
  'media-src https: blob: http://127.0.0.1:47812',
].join('; ');
writeFileSync(join(out, 'app/index.html'), readFileSync(join(root, 'fase0/app/index.html'), 'utf8').replace('__CSP__', csp));
cpSync(join(root, 'fase0/app/style.css'), join(out, 'app/style.css'));
cpSync(join(root, 'fase0/app/compat.js'), join(out, 'app/compat.js'));
for (const f of ['inter.ttf', 'space_grotesk.ttf']) cpSync(join(repo, 'core/designsystem/src/main/res/font', f), join(out, 'app/fonts', f));
for (const [name, size] of [['icon.png', 80], ['largeIcon.png', 130]]) {
  execFileSync('rsvg-convert', ['-w', String(size), '-h', String(size), '-b', '#000000', '-o', join(out, 'app', name), join(repo, 'branding/ondara-mark.svg')]);
}
writeFileSync(join(out, 'app/appinfo.json'), JSON.stringify({
  id: APP_ID, version: VERSION, vendor: 'Ondara (GPL-3.0)', type: 'web', main: 'index.html', title: 'Ondara Pruebas LG',
  icon: 'icon.png', largeIcon: 'largeIcon.png', bgColor: '#000000', iconColor: '#000000', resolution: '1920x1080',
  disableBackHistoryAPI: true, handlesRelaunch: false,
  // ACG (permisos Luna): solo lo que se usa. webOS 26 los aplica si el campo existe; desde webOS 27 es obligatorio.
  requiredACG: ['systemconfig.query', 'audio.operation', 'activity.operation'],
}, null, 2));
cpSync(join(repo, 'LICENSE'), join(out, 'app/LICENSE'));

// ---- Servicio (Node 12.21 en webOS 22) ----
await build({
  entryPoints: [join(root, 'fase0/service/service.ts')],
  bundle: true, platform: 'node', format: 'cjs', target: 'node12', outfile: join(out, 'service/service.js'),
  external: ['webos-service'], legalComments: 'eof', logLevel: 'warning', minify: false,
});
writeFileSync(join(out, 'service/package.json'), JSON.stringify({ name: `${APP_ID}.service`, version: VERSION, main: 'service.js', license: 'GPL-3.0-only' }, null, 2));
writeFileSync(join(out, 'service/services.json'), JSON.stringify({
  id: `${APP_ID}.service`, description: 'Ondara: pruebas de la fase 0 (resolver, proxy local, conexión)',
  services: [{ name: `${APP_ID}.service` }],
}, null, 2));
// Certificado de usar y tirar SOLO para comprobar que tls.createServer funciona en la TV. Se crea en cada build.
const key = join(out, 'service/fase0-key.pem');
const cert = join(out, 'service/fase0-cert.pem');
try {
  execFileSync('openssl', ['req', '-x509', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:prime256v1', '-nodes', '-days', '30',
    '-subj', '/CN=ondara-fase0', '-keyout', key, '-out', cert], { stdio: 'ignore' });
} catch {
  console.warn('openssl no disponible: la prueba TLS dirá «sin certificado»');
}

const bytes = (f) => readFileSync(f).length;
const gz = (f) => execFileSync('gzip', ['-9c', f]).length;
console.log(`App:      main.js ${(bytes(join(out, 'app/main.js')) / 1024).toFixed(0)} KB (${(gz(join(out, 'app/main.js')) / 1024).toFixed(0)} KB gzip)`);
console.log(`Servicio: service.js ${(bytes(join(out, 'service/service.js')) / 1024).toFixed(0)} KB`);
console.log(`Informe → ${PC}`);
if (!existsSync(cert)) console.log('(sin certificado TLS de prueba)');
void appResult;
