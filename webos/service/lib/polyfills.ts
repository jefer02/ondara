// Lo que youtubei.js y @noble usan y no existe en el Node de webOS 22/23 (12.21/12.22) ni en el de 24/25 (16.x).
// Solo se definen si faltan. Sintaxis moderna (?. ?? #privado) la rebaja esbuild con target=node12.
/* eslint-disable no-extend-native */
const g = globalThis as any;

if (typeof g.btoa === 'undefined') g.btoa = (s: string) => Buffer.from(String(s), 'binary').toString('base64');
if (typeof g.atob === 'undefined') g.atob = (s: string) => Buffer.from(String(s), 'base64').toString('binary');

if (typeof g.structuredClone === 'undefined') {
  const clone = (v: any, seen: Map<any, any>): any => {
    if (v === null || typeof v !== 'object') return v;
    if (seen.has(v)) return seen.get(v);
    if (v instanceof Date) return new Date(v.getTime());
    if (v instanceof RegExp) return new RegExp(v.source, v.flags);
    if (ArrayBuffer.isView(v)) return (v as any).slice();
    const out: any = Array.isArray(v) ? [] : {};
    seen.set(v, out);
    for (const k of Object.keys(v)) out[k] = clone(v[k], seen);
    return out;
  };
  g.structuredClone = (v: any) => clone(v, new Map());
}

const def = (proto: any, name: string, fn: unknown) => {
  if (!proto[name]) Object.defineProperty(proto, name, { value: fn, writable: true, configurable: true });
};
function at(this: any, i: number) {
  const n = this.length;
  i = Math.trunc(i) || 0;
  if (i < 0) i += n;
  return i < 0 || i >= n ? undefined : this[i];
}
def(Array.prototype, 'at', at);
def(String.prototype, 'at', at);
for (const T of [Uint8Array, Int8Array, Uint16Array, Int16Array, Uint32Array, Int32Array, Float32Array, Float64Array]) def(T.prototype, 'at', at);
def(Array.prototype, 'findLast', function (this: any[], f: any, t?: any) {
  for (let i = this.length - 1; i >= 0; i--) if (f.call(t, this[i], i, this)) return this[i];
  return undefined;
});
def(Array.prototype, 'findLastIndex', function (this: any[], f: any, t?: any) {
  for (let i = this.length - 1; i >= 0; i--) if (f.call(t, this[i], i, this)) return i;
  return -1;
});
def(String.prototype, 'replaceAll', function (this: string, search: any, rep: any) {
  if (search instanceof RegExp) {
    if (!search.global) throw new TypeError('replaceAll necesita una RegExp global');
    return this.replace(search, rep);
  }
  const s = String(search);
  const parts = this.split(s);
  if (typeof rep === 'function') {
    let out = parts[0];
    let pos = parts[0].length;
    for (let i = 1; i < parts.length; i++) { out += rep(s, pos, this) + parts[i]; pos += s.length + parts[i].length; }
    return out;
  }
  return parts.join(String(rep).replace(/\$\$/g, '$'));
});
def(String.prototype, 'isWellFormed', function (this: string) {
  return !/[\uD800-\uDBFF](?![\uDC00-\uDFFF])|(?:[^\uD800-\uDBFF]|^)[\uDC00-\uDFFF]/.test(this);
});
def(Object, 'hasOwn', (o: object, k: PropertyKey) => Object.prototype.hasOwnProperty.call(o, k));
if (typeof g.CustomEvent === 'undefined') {
  g.CustomEvent = class CustomEvent {
    type: string;
    detail: unknown;
    constructor(type: string, o?: { detail?: unknown }) { this.type = type; this.detail = o && o.detail != null ? o.detail : null; }
  };
}
