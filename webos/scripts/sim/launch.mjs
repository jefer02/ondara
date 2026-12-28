// Lanza un simulador oficial de webOS TV con la app y el depurador remoto (CDP) en `port`.
import { spawn, execSync } from 'node:child_process';
import { existsSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
import { homedir } from 'node:os';

export const SIM_DIR = process.env.WEBOS_SIM_DIR || join(homedir(), 'webos-simuladores');

export function simulatorPath(version) {
  const dir = readdirSync(SIM_DIR).find((d) => d.startsWith(`webOS_TV_${version}_Simulator_`) && !d.endsWith('.zip'));
  if (!dir) throw new Error(`No está el simulador de webOS ${version} en ${SIM_DIR}`);
  const walk = (p) => {
    for (const f of readdirSync(p, { withFileTypes: true })) {
      const full = join(p, f.name);
      if (f.isFile() && /\.appimage$/i.test(f.name)) return full;
      if (f.isDirectory()) { const r = walk(full); if (r) return r; }
    }
    return null;
  };
  const exe = walk(join(SIM_DIR, dir));
  if (!exe) throw new Error(`Sin AppImage en ${dir}`);
  return exe;
}

export function launch(version, appDir, port) {
  const exe = simulatorPath(version);
  try { execSync(`chmod +x "${exe}"`); } catch { /* nada */ }
  if (!existsSync(join(appDir, 'appinfo.json'))) throw new Error('appDir sin appinfo.json');
  try { execSync('pkill -f "webOS_TV_[0-9]*_Simulator" || true'); execSync('sleep 2'); } catch { /* nada */ }
  const child = spawn(exe, [appDir, '{}', `--remote-debugging-port=${port}`, '--ozone-platform=x11', '--no-sandbox'], { stdio: 'ignore', detached: true });
  child.unref();
  return {
    version,
    stop() {
      try { process.kill(-child.pid, 'SIGTERM'); } catch { /* ya cerrado */ }
      try { execSync(`pkill -f "webOS_TV_${version}_Simulator" || true`); } catch { /* nada */ }
    },
  };
}
