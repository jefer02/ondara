// youtubei.js en el servicio JS de webOS (Node 12.21 en webOS 22). Se carga la plataforma «agnóstica» con fetch de
// node-fetch 2 (Node 12 no trae fetch) y con el descifrado del reproductor de YouTube aislado (evaluatePlayerScript).
import './polyfills';
import crypto from 'crypto';
import vm from 'vm';
import nodeFetch, { Headers, Request, Response } from 'node-fetch';
// Ruta interna a propósito: Platform debe cargarse antes que el resto de youtubei.js (dependencias circulares).
import { Platform } from '../../node_modules/youtubei.js/dist/src/utils/Utils.js';
import { Innertube, UniversalCache } from '../../node_modules/youtubei.js/dist/src/platform/lib.js';

class MemoryCache {
  private m = new Map<string, ArrayBuffer>();
  async get(k: string) { return this.m.get(k); }
  async set(k: string, v: ArrayBuffer) { this.m.set(k, v); }
  async remove(k: string) { this.m.delete(k); }
}

function uuidv4(): string {
  const b = crypto.randomBytes(16);
  b[6] = (b[6] & 0x0f) | 0x40;
  b[8] = (b[8] & 0x3f) | 0x80;
  const h = b.toString('hex');
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`;
}

/**
 * Ejecuta el script de descifrado del reproductor de YouTube aislado y devuelve solo texto.
 * - Contexto vacío: no se le pasa ningún objeto del servicio (un `URL` del anfitrión bastaría para llegar a su
 *   `Function` y de ahí a `process`).
 * - Sin generación de código desde texto (`eval`/`new Function` fallan dentro) y con plazo de 5 s.
 * `vm` no es una frontera de seguridad del sistema: es una capa más dentro de la jaula de webOS (ver FASE0.md).
 */
export function evaluatePlayerScript(data: { output: string }, env: Record<string, any>): Record<string, unknown> {
  const props: string[] = [];
  if (typeof env.n === 'string') props.push(`n: process(${JSON.stringify(env.n)}).n`);
  if (typeof env.sig === 'string') props.push(`sig: process("", ${JSON.stringify(env.sp || '')}, ${JSON.stringify(env.sig)}).sig`);
  const sandbox = vm.createContext(Object.create(null), { codeGeneration: { strings: false, wasm: false } });
  const code = `(function(){${data.output}\nvar __r = { ${props.join(', ')} };` +
    ' return { n: typeof __r.n === "string" ? __r.n : undefined, sig: typeof __r.sig === "string" ? __r.sig : undefined }; })()';
  const result = vm.runInContext(code, sandbox, { timeout: 5000 });
  const out: Record<string, unknown> = {};
  if (result && typeof result.n === 'string') out.n = String(result.n);
  if (result && typeof result.sig === 'string') out.sig = String(result.sig);
  return out;
}

/** fetch con plazo: con pérdida de paquetes una conexión colgada no debe bloquear el resolver para siempre. */
export function fetchWithTimeout(input: any, init?: any): Promise<any> {
  return nodeFetch(input, { ...(init || {}), timeout: (init && init.timeout) || 15000 });
}

let loaded = false;
function load() {
  if (loaded) return;
  loaded = true;
  (Platform as any).load({
    runtime: 'node',
    server: true,
    Cache: MemoryCache,
    sha1Hash: async (d: string) => crypto.createHash('sha1').update(d).digest('hex'),
    uuidv4,
    eval: evaluatePlayerScript,
    fetch: fetchWithTimeout,
    Request,
    Response,
    Headers,
    FormData: undefined,
    File: undefined,
    ReadableStream: undefined,
    CustomEvent: (globalThis as any).CustomEvent,
  });
}

let session: Promise<any> | null = null;
let cache: any = null;
/** Sesión de InnerTube. La caché (con el reproductor ya analizado) sobrevive a resetSession: pedir otro visitor_id
 * no obliga a volver a descargar y analizar base.js, que en la CPU de una TV es lo más caro. */
export function innertube(): Promise<any> {
  load();
  if (!cache) cache = new (UniversalCache as any)(false);
  if (!session) {
    session = (Innertube as any).create({ cache, fetch: fetchWithTimeout, retrieve_player: true });
    session!.catch(() => { session = null; });
  }
  return session!;
}

export function resetSession() { session = null; }

export { nodeFetch };
