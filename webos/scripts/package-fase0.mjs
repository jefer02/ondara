// Empaqueta la app de pruebas con la herramienta oficial de LG (ares-package) y, con --install, la instala y abre.
// TV=<nombre en ares-setup-device> elige el televisor (por defecto «tv»).
import { execFileSync } from 'node:child_process';
import { readdirSync, renameSync, rmSync } from 'node:fs';
import { join } from 'node:path';

const root = new URL('..', import.meta.url).pathname;
const run = (cmd, args) => execFileSync(cmd, args, { cwd: root, stdio: 'inherit' });
run(process.execPath, ['scripts/fase0.mjs']);
// Por si una ejecución en el PC (npm run fase0:pc) dejó su registro de vida dentro de dist.
rmSync(join(root, 'dist/fase0/service/vida'), { recursive: true, force: true });
for (const f of readdirSync(join(root, 'dist'))) if (f.endsWith('.ipk')) rmSync(join(root, 'dist', f));
run('npx', ['ares-package', 'dist/fase0/app', 'dist/fase0/service', '-o', 'dist', '--no-minify']);
const ipk = readdirSync(join(root, 'dist')).find((f) => f.startsWith('app.ondara.lg.fase0_') && f.endsWith('.ipk'));
const version = ipk.split('_')[1];
const name = `Ondara-TV-LG-fase0-${version}.ipk`;
renameSync(join(root, 'dist', ipk), join(root, 'dist', name));
console.log(`\nPaquete: dist/${name}`);
if (process.argv.includes('--install')) {
  const device = process.env.TV || 'tv';
  run('npx', ['ares-install', '--device', device, join('dist', name)]);
  run('npx', ['ares-launch', '--device', device, 'app.ondara.lg.fase0']);
}
