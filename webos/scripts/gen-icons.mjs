// Genera app/src/theme/icons.ts desde core/designsystem/.../icon/OndaraIcons.kt: interpreta el pequeño lenguaje de
// trazos de Compose (moveTo, lineTo, curveTo, arcTo, close y los ayudantes circle, line, roundRect, heart, star) y
// lo convierte en rutas SVG de 24 × 24. Si un icono usa algo desconocido se avisa y se omite (nunca se inventa).
import { readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const root = new URL('..', import.meta.url).pathname;
const src = readFileSync(join(root, '..', 'core/designsystem/src/main/kotlin/app/ondara/core/designsystem/icon/OndaraIcons.kt'), 'utf8');

const n = (v) => String(Math.round(v * 1000) / 1000);
const helpers = {
  moveTo: (x, y) => `M${n(x)} ${n(y)}`,
  lineTo: (x, y) => `L${n(x)} ${n(y)}`,
  curveTo: (a, b, c, d, e, f) => `C${n(a)} ${n(b)} ${n(c)} ${n(d)} ${n(e)} ${n(f)}`,
  arcTo: (rx, ry, rot, large, sweep, x, y) => `A${n(rx)} ${n(ry)} ${n(rot)} ${large ? 1 : 0} ${sweep ? 1 : 0} ${n(x)} ${n(y)}`,
  close: () => 'Z',
  line: (x1, y1, x2, y2) => `M${n(x1)} ${n(y1)}L${n(x2)} ${n(y2)}`,
  circle: (cx, cy, r) => `M${n(cx - r)} ${n(cy)}A${n(r)} ${n(r)} 0 1 1 ${n(cx + r)} ${n(cy)}A${n(r)} ${n(r)} 0 1 1 ${n(cx - r)} ${n(cy)}Z`,
  roundRect: (x, y, w, h, r) => [
    `M${n(x + r)} ${n(y)}L${n(x + w - r)} ${n(y)}A${n(r)} ${n(r)} 0 0 1 ${n(x + w)} ${n(y + r)}`,
    `L${n(x + w)} ${n(y + h - r)}A${n(r)} ${n(r)} 0 0 1 ${n(x + w - r)} ${n(y + h)}`,
    `L${n(x + r)} ${n(y + h)}A${n(r)} ${n(r)} 0 0 1 ${n(x)} ${n(y + h - r)}`,
    `L${n(x)} ${n(y + r)}A${n(r)} ${n(r)} 0 0 1 ${n(x + r)} ${n(y)}Z`,
  ].join(''),
};

// Ayudantes sin argumentos definidos en el propio archivo (heart, star): se interpretan con las mismas reglas.
function bodyOf(text, start) {
  let depth = 0;
  for (let i = start; i < text.length; i++) {
    if (text[i] === '{') depth++;
    else if (text[i] === '}') { depth--; if (depth === 0) return text.slice(start + 1, i); }
  }
  throw new Error('llave sin cerrar');
}
for (const m of src.matchAll(/private fun PathBuilder\.(\w+)\(\)\s*\{/g)) {
  const body = bodyOf(src, m.index + m[0].length - 1);
  helpers[m[1]] = () => interpret(body);
}

function args(text) {
  return text.split(',').map((s) => s.trim()).filter(Boolean).map((s) => {
    if (s === 'true' || s === 'false') return s === 'true';
    const v = Number(s.replace(/f$/, ''));
    if (Number.isNaN(v)) throw new Error(`argumento no numérico: ${s}`);
    return v;
  });
}

function interpret(block) {
  const out = [];
  for (const stmt of block.split(/;|\n/).map((s) => s.trim()).filter(Boolean)) {
    const m = /^(\w+)\(([^()]*)\)$/.exec(stmt);
    if (!m || !helpers[m[1]]) throw new Error(`instrucción desconocida: ${stmt}`);
    out.push(helpers[m[1]](...args(m[2])));
  }
  return out.join('');
}

const icons = {};
const skipped = [];
for (const m of src.matchAll(/val (\w+) by lazy \{\s*build\("(\w+)"\)\s*\{/g)) {
  const name = m[1];
  try {
    const body = bodyOf(src, m.index + m[0].length - 1);
    const parts = [];
    let i = 0;
    while (i < body.length) {
      const sm = /\b(stroke|fill)(?:\(([0-9.]+)f\))?\s*\{/y;
      const rest = body.slice(i);
      const found = /\b(stroke|fill)(?:\(([0-9.]+)f\))?\s*\{/.exec(rest);
      if (!found) { if (rest.trim()) throw new Error(`resto sin interpretar: ${rest.trim().slice(0, 40)}`); break; }
      if (rest.slice(0, found.index).trim().replace(/;/g, '')) throw new Error(`código fuera de trazos: ${rest.slice(0, found.index).trim().slice(0, 40)}`);
      const inner = bodyOf(rest, found.index + found[0].length - 1);
      parts.push({ kind: found[1], width: found[2] ? Number(found[2]) : 2, d: interpret(inner) });
      i += found.index + found[0].length + inner.length + 1;
      void sm;
    }
    if (!parts.length) throw new Error('sin trazos');
    icons[name] = parts;
  } catch (e) {
    skipped.push(`${name} (${e.message})`);
  }
}

const out = join(root, 'app/src/theme/icons.ts');
writeFileSync(out, `/* GENERADO por scripts/gen-icons.mjs desde OndaraIcons.kt (Android). No editar a mano. */\n` +
  `export interface IconPart { kind: 'stroke' | 'fill'; width: number; d: string }\n` +
  `export const ICONS: Record<string, IconPart[]> = ${JSON.stringify(icons)};\n` +
  `export type IconName = ${Object.keys(icons).map((k) => `'${k}'`).join(' | ')};\n`);
console.log(`iconos: ${Object.keys(icons).length} generados${skipped.length ? `; omitidos: ${skipped.join(', ')}` : ''}`);
