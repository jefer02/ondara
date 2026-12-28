// Casos del aislamiento del script de YouTube: se comparten entre node --test y los binarios antiguos de Node.
import { evaluatePlayerScript } from '../service/lib/youtube';

const run = (body: string, env: Record<string, string> = { n: 'abc' }) =>
  evaluatePlayerScript({ output: `var exportedVars = {}; function process(n) { ${body} }` }, env);

export function sandboxCases(): { name: string; ok: boolean; detail?: string }[] {
  const out: { name: string; ok: boolean; detail?: string }[] = [];
  const expect = (name: string, fn: () => boolean) => {
    try { out.push({ name, ok: fn() }); } catch (e: any) { out.push({ name, ok: false, detail: String(e && e.message) }); }
  };
  expect('devuelve n como texto', () => run('return { n: n.split("").reverse().join("") };').n === 'cba');
  expect('sin process/require/globalThis del servicio', () =>
    run('return { n: [typeof require, typeof module, typeof Buffer, typeof setTimeout].join(",") };').n === 'undefined,undefined,undefined,undefined');
  expect('constructor.constructor no genera código', () => {
    const r = run('try { return { n: String(this.constructor.constructor("return typeof process")()) }; } catch (e) { return { n: "bloqueado" }; }');
    return r.n === 'bloqueado';
  });
  expect('eval y Function bloqueados', () => run('try { return { n: String(eval("1+1")) }; } catch (e) { return { n: "bloqueado" }; }').n === 'bloqueado');
  expect('un objeto no texto se descarta', () => run('return { n: { toString: function () { return "x"; } } };').n === undefined);
  expect('bucle infinito cortado por el plazo', () => {
    const t0 = Date.now();
    try { run('for (;;) {}'); return false; } catch (e: any) { return /timed out/i.test(String(e.message)) && Date.now() - t0 < 8000; }
  });
  return out;
}
