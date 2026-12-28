// Pruebas de la fase 1 en los simuladores oficiales de webOS TV (22–26): foco con flechas y puntero, Atrás según la
// norma de LG, diálogo, memoria de foco, niveles, virtualización y capturas. Uso:
//   node scripts/sim/fase1.mjs [22 23 24 25 26]     (por defecto todos; requiere `node scripts/build.mjs --dev`)
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { connect } from './cdp.mjs';
import { launch } from './launch.mjs';

const root = new URL('../..', import.meta.url).pathname;
const appDir = join(root, 'dist/app');
const shots = join(root, 'docs/capturas/fase1');
mkdirSync(shots, { recursive: true });
const versions = process.argv.slice(2).length ? process.argv.slice(2) : ['22', '23', '24', '25', '26'];
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function waitFor(c, expr, ms = 15000) {
  const end = Date.now() + ms;
  while (Date.now() < end) { try { if (await c.evaluate(expr)) return true; } catch { /* recargando */ } await sleep(100); }
  return false;
}

async function run(version) {
  const port = 9400 + Number(version);
  let sim = launch(version, appDir, port);
  const results = [];
  const check = (name, ok, detail) => { results.push({ name, ok: !!ok, detail }); console.log(`  ${ok ? '✔' : '✖'} ${name}${detail ? ' · ' + detail : ''}`); };
  let c;
  // Capturas solo del mínimo (22) y del más nuevo (26), salvo SHOTS=all: no se suben imágenes de más al repositorio.
  const keepShots = process.env.SHOTS === 'all' || version === '22' || version === '26';
  const shot = async (name) => { if (keepShots) await shot('${name}'); };
  try {
    try {
      c = await connect(port, (t) => t.type === 'page' && t.url.includes('/dist/app/index.html'));
    } catch {
      // El simulador a veces no arranca a la primera: un reintento.
      sim.stop(); await sleep(3000); sim = launch(version, appDir, port);
      c = await connect(port, (t) => t.type === 'page' && t.url.includes('/dist/app/index.html'));
    }
    await c.send('Page.enable');
    // Estado limpio: sin prueba previa (se verá la bienvenida) y en Automático.
    await c.evaluate("localStorage.clear(); location.hash=''; location.reload(); true");
    const intro = await waitFor(c, "!!document.querySelector('.intro')");
    const st = async () => c.evaluate(`(() => { const f = document.querySelectorAll('[data-f]'); const el = f[0]; const r = el ? el.getBoundingClientRect() : null;
      return { count: f.length, key: el ? el.dataset.fkey : null, zone: el ? (el.closest('[data-zone]') || {dataset:{}}).dataset.zone : null,
        visible: !!r && r.width > 0 && r.right > 0 && r.left < innerWidth && r.bottom > 0 && r.top < innerHeight,
        route: window.__ondara && window.__ondara.app.route.value, tier: document.documentElement.dataset.tier,
        sidebarOpen: !!document.querySelector('.sidebar.open'), dialog: !!document.querySelector('[data-zone=dialog]'),
        ua: navigator.userAgent.match(/Chrome\\/\\d+/)[0], webos: document.documentElement.dataset.webos }; })()`);
    check('bienvenida del primer inicio con prueba de animación', intro);
    await shot('01-bienvenida');
    await waitFor(c, "!!document.querySelector('.shell') && !!document.querySelector('[data-f]')", 20000);
    await sleep(400);
    let s = await st();
    check(`motor ${s.ua}, webOS estimado ${s.webos}, nivel inicial ${s.tier}`, ['alto', 'medio', 'bajo'].includes(s.tier));
    check('tras la bienvenida hay un único foco visible en la pantalla', s.count === 1 && s.visible && s.zone === 'screen', `${s.count} foco(s) en ${s.key}`);
    await shot('02-inicio');

    await c.key('left'); await sleep(450); s = await st();
    check('izquierda → barra lateral abierta en el destino actual', s.zone === 'sidebar' && s.key === 'nav-home' && s.sidebarOpen, s.key);
    await shot('03-barra');
    for (let i = 0; i < 4; i++) { await c.key('down'); await sleep(120); }
    s = await st();
    check('abajo ×4 en la barra → Ajustes', s.key === 'nav-settings', s.key);
    await c.key('ok'); await sleep(700); s = await st();
    check('OK abre Ajustes y el foco entra en su contenido', s.route === 'settings' && s.zone === 'screen' && s.count === 1, `${s.route} ${s.key}`);
    await c.key('down'); await c.key('down'); await c.key('down'); await sleep(300); s = await st();
    check('abajo ×3 en Ajustes → «Bajo»', s.key === 'tier-bajo', s.key);
    await c.key('ok'); await sleep(300); s = await st();
    check('OK en «Bajo» aplica el nivel Bajo', s.tier === 'bajo', s.tier);
    await shot('04-ajustes-bajo');
    for (let i = 0; i < 3; i++) { await c.key('up'); await sleep(120); }
    await c.key('ok'); await sleep(300); s = await st();
    const auto = await c.evaluate('window.__ondara.app.autoTier.value');
    check('vuelve a Automático (nivel del gobernador) y el foco sigue en su sitio tras volver a pintar', s.key === 'tier-auto' && s.tier === auto && s.count === 1, `${s.key}, nivel ${s.tier}`);
    await c.key('down'); await c.key('down'); await sleep(200);

    // Puntero (Magic Remote): pasar por encima mueve el foco; una flecha sigue desde ahí.
    const box = await c.evaluate("(() => { const r = document.querySelector('[data-fkey=\"tier-auto\"]').getBoundingClientRect(); return {x: r.left + r.width/2, y: r.top + r.height/2}; })()");
    // CDP recibe el ratón en píxeles de pantalla en los simuladores 22–23 (Chromium < 100) y en píxeles CSS en 24+.
    const dpr = (await c.evaluate('parseInt(navigator.userAgent.match(/Chrome\\/(\\d+)/)[1], 10)')) < 100 ? await c.evaluate('devicePixelRatio') : 1;
    await c.send('Input.dispatchMouseEvent', { type: 'mouseMoved', x: box.x * dpr - 40, y: box.y * dpr });
    await sleep(60);
    await c.send('Input.dispatchMouseEvent', { type: 'mouseMoved', x: box.x * dpr, y: box.y * dpr });
    await sleep(250); s = await st();
    check('el puntero sobre «Automático» le da el foco', s.key === 'tier-auto' && s.count === 1, s.key);
    await c.key('down'); await sleep(250); s = await st();
    check('una flecha tras el puntero sigue desde ahí (abajo → «Alto»)', s.key === 'tier-alto', s.key);
    await c.key('down'); await c.key('down'); await sleep(200);
    const rememberedKey = (await st()).key;

    // Atrás: contenido → barra; barra → Inicio; Inicio → salir según LG.
    await c.key('back'); await sleep(300); s = await st();
    check('Atrás desde el contenido → barra lateral', s.zone === 'sidebar', s.key);
    await c.key('back'); await sleep(700); s = await st();
    check('Atrás desde la barra (fuera de Inicio) → Inicio con la barra enfocada', s.route === 'home' && s.zone === 'sidebar', `${s.route} ${s.key}`);
    await c.evaluate("window.__exitCalls = 0; window.__ondara.exitHooks.platformBack = () => { window.__exitCalls++; }; true");
    await c.key('back'); await sleep(300);
    const exits = await c.evaluate('window.__exitCalls');
    check('Atrás en Inicio sin música → platformBack() (webOS pregunta si salir)', exits === 1, `llamadas ${exits}`);

    // Con música: diálogo propio que atrapa el foco; Atrás lo cierra y el foco vuelve.
    await c.evaluate('window.__ondara.app.isPlaying.value = true; true');
    await c.key('back'); await sleep(450); s = await st();
    check('con música, Atrás en Inicio abre «¿Salir de Ondara?» con el foco dentro', s.dialog && s.zone === 'dialog' && s.count === 1, s.key);
    await shot('05-salir');
    await c.key('left'); await c.key('up'); await sleep(200); s = await st();
    check('el diálogo atrapa el foco (flechas no salen)', s.zone === 'dialog', s.key);
    await c.key('back'); await sleep(450); s = await st();
    check('Atrás cierra el diálogo y el foco vuelve a la barra', !s.dialog && s.zone === 'sidebar' && s.count === 1, s.key);
    await c.evaluate('window.__ondara.app.isPlaying.value = false; true');

    // Memoria de foco al volver a Ajustes.
    for (let i = 0; i < 4; i++) { await c.key('down'); await sleep(80); }
    await c.key('ok'); await sleep(700); s = await st();
    check('al volver a Ajustes se recupera el mismo elemento', s.key === rememberedKey, `${s.key} (antes ${rememberedKey})`);

    // Laboratorio: filas virtualizadas de 200 elementos y tirones con la flecha mantenida.
    await c.evaluate("location.hash = '#lab'; location.reload(); true");
    await sleep(500);
    await waitFor(c, "!!document.querySelector('.row-cell') && !!document.querySelector('[data-f]')");
    await c.evaluate(`window.__frames = []; (function loop(t){ window.__frames.push(t); if (window.__frames.length < 100000) requestAnimationFrame(loop); })(performance.now()); true`);
    for (let i = 0; i < 40; i++) { await c.key('right'); await sleep(90); }
    for (let i = 0; i < 6; i++) { await c.key('down'); await sleep(140); }
    for (let i = 0; i < 20; i++) { await c.key('right'); await sleep(90); }
    await sleep(500);
    const lab = await c.evaluate(`(() => { const t = window.__frames; let jank = 0; for (let i = 1; i < t.length; i++) if (t[i] - t[i-1] > 25) jank++;
      return { frames: t.length, jank, cells: document.querySelectorAll('.row-cell').length, focused: document.querySelectorAll('[data-f]').length,
        key: (document.querySelector('[data-f]') || {dataset:{}}).dataset.fkey, heap: performance.memory ? Math.round(performance.memory.usedJSHeapSize / 1048576) : null }; })()`);
    s = await st();
    check('virtualización: 8 filas × 200 elementos con pocas celdas en el DOM', lab.cells < 120, `${lab.cells} celdas, foco ${lab.key}`);
    check('tras 66 pulsaciones sigue habiendo un único foco visible', lab.focused === 1 && s.visible, lab.key);
    const pct = lab.frames ? (lab.jank / lab.frames) * 100 : 100;
    check(`tirones con la flecha mantenida (simulador, no TV): ${pct.toFixed(1)} %`, true, `${lab.jank}/${lab.frames} fotogramas > 25 ms · montón JS ${lab.heap} MB`);
    await shot('06-filas');
    // Pantalla no compatible: se fuerza un motor antiguo con el agente de usuario.
    await c.send('Network.enable');
    await c.send('Network.setUserAgentOverride', { userAgent: 'Mozilla/5.0 (Web0S; Linux/SmartTV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/68.0.3440.106 Safari/537.36 WebAppManager' });
    await c.evaluate("location.hash=''; location.reload(); true");
    await sleep(500);
    await waitFor(c, "!!document.getElementById('unsupported')");
    await sleep(300);
    const unsupported = await c.evaluate("getComputedStyle(document.getElementById('unsupported')).display !== 'none' && !document.querySelector('.shell')");
    check('webOS 5 (Chromium 68) muestra el aviso de televisor no compatible', unsupported);
    await shot('07-no-compatible');
  } catch (e) {
    check('ERROR', false, String(e.message || e));
  } finally {
    try { c && c.close(); } catch { /* nada */ }
    sim.stop();
    await sleep(1500);
  }
  return results;
}

const report = {};
for (const v of versions) {
  console.log(`\n== Simulador webOS ${v}`);
  report[v] = await run(v);
}
writeFileSync(join(shots, 'resultados.json'), JSON.stringify(report, null, 2));
const failed = Object.values(report).flat().filter((r) => !r.ok);
console.log(`\n${failed.length ? '✖' : '✔'} ${Object.values(report).flat().length - failed.length}/${Object.values(report).flat().length} comprobaciones`);
process.exit(failed.length ? 1 : 0);
