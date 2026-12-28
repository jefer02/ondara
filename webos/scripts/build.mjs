// Compila Ondara TV para LG en dist/app (y dist/service cuando existe). Uso:
//   node scripts/build.mjs            compilación de usuario (minificada, sin laboratorio de foco)
//   node scripts/build.mjs --dev      desarrollo: mapas de código y #lab (laboratorio de foco)
//   node scripts/build.mjs --package  además genera dist/Ondara-TV-LG-<versión>.ipk con ares-package
import { build } from 'esbuild';
import { cpSync, existsSync, mkdirSync, readFileSync, readdirSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { join } from 'node:path';

const root = new URL('..', import.meta.url).pathname;
const repo = join(root, '..');
const dev = process.argv.includes('--dev');
const pkg = JSON.parse(readFileSync(join(root, 'package.json'), 'utf8'));
const VERSION = pkg.version;
const APP_ID = 'app.ondara.lg';
const out = join(root, 'dist');
const appOut = join(out, 'app');
const serviceOut = join(out, 'service');

execFileSync(process.execPath, [join(root, 'scripts/gen-theme.mjs')], { stdio: 'inherit' });
execFileSync(process.execPath, [join(root, 'scripts/gen-icons.mjs')], { stdio: 'inherit' });

rmSync(appOut, { recursive: true, force: true });
rmSync(serviceOut, { recursive: true, force: true });
mkdirSync(join(appOut, 'fonts'), { recursive: true });
mkdirSync(join(appOut, 'img'), { recursive: true });

const d = new Date();
const BUILD_ID = `${d.getFullYear()}${String(d.getMonth() + 1).padStart(2, '0')}${String(d.getDate()).padStart(2, '0')}-${d.toTimeString().slice(0, 5).replace(':', '')}`;

const result = await build({
  entryPoints: { main: join(root, 'app/src/main.tsx') },
  bundle: true, minify: !dev, sourcemap: dev ? 'inline' : false, format: 'iife',
  // Chromium 87 = webOS 22, el mínimo. esbuild rebaja la sintaxis; las API nuevas (at, structuredClone…) no se usan.
  target: ['chrome87'],
  jsx: 'automatic', jsxImportSource: 'preact',
  loader: { '.ttf': 'file', '.svg': 'file' },
  external: ['fonts/*', 'img/*'],
  outdir: appOut, metafile: true, legalComments: 'eof', logLevel: 'warning',
  define: { __DEV__: String(dev), __APP_VERSION__: JSON.stringify(VERSION), __BUILD_ID__: JSON.stringify(BUILD_ID) },
});

const csp = [
  "default-src 'none'",
  "script-src 'self' file:",
  "style-src 'self' file:",
  "font-src 'self' file:",
  "img-src 'self' file: data: https://*.ytimg.com https://*.googleusercontent.com https://*.ggpht.com https://*.scdn.co",
  // Servicio local (proxy MSE y API de la app): solo 127.0.0.1.
  'connect-src http://127.0.0.1:47812',
  'media-src https: blob: http://127.0.0.1:47812',
].join('; ');
writeFileSync(join(appOut, 'index.html'), readFileSync(join(root, 'app/index.html'), 'utf8').replace('__CSP__', csp));
cpSync(join(root, 'app/compat.js'), join(appOut, 'compat.js'));
for (const f of ['inter.ttf', 'space_grotesk.ttf']) cpSync(join(repo, 'core/designsystem/src/main/res/font', f), join(appOut, 'fonts', f));
// Marca clara (sobre negro) del repositorio, recortada al trazo para la barra lateral; con más aire para el lanzador.
const mark = readFileSync(join(repo, 'branding/ondara-mark-inverted.svg'), 'utf8');
if (!mark.includes('viewBox="0 0 108 108"')) throw new Error('ondara-mark-inverted.svg cambió: revisar el recorte');
writeFileSync(join(appOut, 'img/mark.svg'), mark.replace('viewBox="0 0 108 108"', 'viewBox="22 22 64 64"'));
const launcherSvg = join(out, 'launcher-mark.svg');
writeFileSync(launcherSvg, mark.replace('viewBox="0 0 108 108"', 'viewBox="14 14 80 80"'));
execFileSync('rsvg-convert', ['-w', '80', '-h', '80', '-b', '#000000', '-o', join(appOut, 'icon.png'), launcherSvg]);
execFileSync('rsvg-convert', ['-w', '130', '-h', '130', '-b', '#000000', '-o', join(appOut, 'largeIcon.png'), launcherSvg]);
rmSync(launcherSvg);
writeFileSync(join(appOut, 'appinfo.json'), JSON.stringify({
  id: APP_ID, version: VERSION, vendor: 'Ondara (GPL-3.0)', type: 'web', main: 'index.html', title: 'Ondara',
  icon: 'icon.png', largeIcon: 'largeIcon.png', bgColor: '#000000', iconColor: '#000000', splashBackground: '',
  resolution: '1920x1080', disableBackHistoryAPI: true, handlesRelaunch: false,
  // Permisos Luna (ACG): solo los que se usan. webOS 26 los aplica si el campo existe; desde webOS 27 es obligatorio.
  requiredACG: ['systemconfig.query', 'audio.operation', 'activity.operation'],
}, null, 2));
cpSync(join(repo, 'LICENSE'), join(appOut, 'LICENSE'));
writeFileSync(join(appOut, 'NOTICE.txt'), [
  'Ondara TV para LG — GPL-3.0 (ver LICENSE). Código fuente: https://github.com/jefer02/ondara',
  'Incluye: Preact y @preact/signals (MIT), youtubei.js (MIT), @noble/curves y @noble/hashes (MIT), node-fetch (MIT), multicast-dns (MIT).',
  'Tipografías Inter y Space Grotesk: SIL Open Font License 1.1.',
].join('\n') + '\n');

// Servicio JS (desde la fase 3).
const serviceEntry = join(root, 'service/service.ts');
if (existsSync(serviceEntry)) {
  mkdirSync(serviceOut, { recursive: true });
  await build({
    entryPoints: [serviceEntry], bundle: true, platform: 'node', format: 'cjs', target: 'node12',
    outfile: join(serviceOut, 'service.js'), external: ['webos-service'], legalComments: 'eof', logLevel: 'warning', minify: !dev,
    define: { __APP_VERSION__: JSON.stringify(VERSION) },
  });
  writeFileSync(join(serviceOut, 'package.json'), JSON.stringify({ name: `${APP_ID}.service`, version: VERSION, main: 'service.js', license: 'GPL-3.0-only' }, null, 2));
  writeFileSync(join(serviceOut, 'services.json'), JSON.stringify({ id: `${APP_ID}.service`, description: 'Ondara: catálogo, resolución y conexión con el teléfono', services: [{ name: `${APP_ID}.service` }] }, null, 2));
}

const size = (f) => readFileSync(f).length;
const gz = (f) => execFileSync('gzip', ['-9c', f]).length;
const js = join(appOut, 'main.js');
const css = join(appOut, 'main.css');
console.log(`app: main.js ${(size(js) / 1024).toFixed(0)} KB (${(gz(js) / 1024).toFixed(1)} KB gzip) · main.css ${(gz(css) / 1024).toFixed(1)} KB gzip${dev ? ' · DEV' : ''}`);
if (!dev && gz(js) > 250 * 1024) { console.error('El JavaScript inicial pasa de 250 KB comprimidos'); process.exit(1); }
void result;

if (process.argv.includes('--package')) {
  for (const f of readdirSync(out)) if (f.endsWith('.ipk')) rmSync(join(out, f));
  const args = ['ares-package', 'dist/app', ...(existsSync(serviceOut) ? ['dist/service'] : []), '-o', 'dist'];
  execFileSync('npx', args, { cwd: root, stdio: 'inherit' });
  const ipk = readdirSync(out).find((f) => f.startsWith(`${APP_ID}_`) && f.endsWith('.ipk'));
  const name = `Ondara-TV-LG-${VERSION}.ipk`;
  renameSync(join(out, ipk), join(out, name));
  console.log(`paquete: dist/${name}`);
}
