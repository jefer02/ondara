// Compila las pruebas con esbuild y las ejecuta con node --test. Con NODE_COMPAT="ruta1:ruta2" ejecuta además las
// pruebas de compatibilidad del servicio (tests/compat/*.ts) con esos binarios de Node (p. ej. 12.21.0 de webOS 22).
import { build } from 'esbuild';
import { readdirSync, rmSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { join } from 'node:path';

const root = new URL('..', import.meta.url).pathname;
const out = join(root, 'dist/tests');
rmSync(out, { recursive: true, force: true });
const tests = readdirSync(join(root, 'tests')).filter((f) => f.endsWith('.test.ts')).map((f) => join(root, 'tests', f));
await build({ entryPoints: tests, bundle: true, platform: 'node', format: 'cjs', target: 'node20', outdir: out, outExtension: { '.js': '.cjs' }, logLevel: 'warning', jsx: 'automatic', jsxImportSource: 'preact', loader: { '.css': 'empty' }, define: { __DEV__: 'false', __APP_VERSION__: '"test"', __BUILD_ID__: '"test"' } });
let code = spawnSync(process.execPath, ['--test', ...readdirSync(out).map((f) => join(out, f))], { stdio: 'inherit' }).status ?? 1;

const compat = readdirSync(join(root, 'tests/compat')).filter((f) => f.endsWith('.ts')).map((f) => join(root, 'tests/compat', f));
await build({ entryPoints: compat, bundle: true, platform: 'node', format: 'cjs', target: 'node12', outdir: join(out, 'compat'), outExtension: { '.js': '.cjs' }, logLevel: 'warning' });
const bins = (process.env.NODE_COMPAT || '').split(':').filter(Boolean);
for (const bin of bins) {
  for (const f of readdirSync(join(out, 'compat'))) {
    const r = spawnSync(bin, [join(out, 'compat', f)], { stdio: 'inherit', timeout: 180000 });
    if (r.status !== 0) code = 1;
  }
}
if (!bins.length) console.log('(sin NODE_COMPAT: no se probaron binarios antiguos de Node)');
process.exit(code);
