// Ondara Connect v2: SPAKE2, pruebas de autenticación y claves de sesión (docs/connect/PROTOCOLO.md §4 y §5).
// Sin criptografía propia: la aritmética de P-256 es de @noble/curves y SHA-256/HMAC/HKDF de @noble/hashes
// (ambas auditadas). Aquí solo se compone lo que el protocolo describe, igual que core/connect en Kotlin.
import { p256 } from '@noble/curves/nist.js';
import { sha256 } from '@noble/hashes/sha2.js';
import { hmac } from '@noble/hashes/hmac.js';
import { hkdf } from '@noble/hashes/hkdf.js';

const Point = p256.Point;
const N_ORDER: bigint = Point.Fn.ORDER;
const enc = new TextEncoder();

export const M_HEX =
  '0464cc31cad86d5073e91a436551bf8c43efbbb8d65852b2f3dd4dea9d893bcace8d692c3075f5e7a940bd62d74bd50383295aca9929a01485f9df8304b7b9f97e';
export const N_HEX =
  '04edb5ec8b81017cf4ae9fcfc36fb2a102fefe507c19f68df97672875e7514acd07bb42dffd29699909f7c8d12de457b82e90fd9530d4734cbdfbd533a98c05d9a';

const POINT_M = Point.fromBytes(hexToBytes(M_HEX));
const POINT_N = Point.fromBytes(hexToBytes(N_HEX));

export function hexToBytes(hex: string): Uint8Array {
  if (hex.length % 2 !== 0 || /[^0-9a-f]/i.test(hex)) throw new Error('hex inválido');
  const out = new Uint8Array(hex.length / 2);
  for (let i = 0; i < out.length; i++) out[i] = parseInt(hex.substr(i * 2, 2), 16);
  return out;
}

export function bytesToHex(b: Uint8Array): string {
  let s = '';
  for (let i = 0; i < b.length; i++) s += (b[i] < 16 ? '0' : '') + b[i].toString(16);
  return s;
}

export function concat(...parts: Uint8Array[]): Uint8Array {
  let len = 0;
  for (const p of parts) len += p.length;
  const out = new Uint8Array(len);
  let o = 0;
  for (const p of parts) { out.set(p, o); o += p.length; }
  return out;
}

function bytesToBigInt(b: Uint8Array): bigint {
  return BigInt('0x' + (bytesToHex(b) || '0'));
}

function bigIntTo32(v: bigint): Uint8Array {
  return hexToBytes(v.toString(16).padStart(64, '0'));
}

/** Comparación en tiempo constante. */
export function equalBytes(a: Uint8Array, b: Uint8Array): boolean {
  if (a.length !== b.length) return false;
  let d = 0;
  for (let i = 0; i < a.length; i++) d |= a[i] ^ b[i];
  return d === 0;
}

export function pinScalar(code: string): bigint {
  if (!/^[0-9]{6}$/.test(code)) throw new Error('El código son 6 dígitos');
  return bytesToBigInt(sha256(enc.encode('ondara/connect/1 pin:' + code))) % N_ORDER;
}

/** Escalar aleatorio en [1, n−1] (uniforme salvo sesgo despreciable de 2^-128). */
export function randomScalar(random: (n: number) => Uint8Array): bigint {
  for (;;) {
    const v = bytesToBigInt(random(48)) % N_ORDER;
    if (v !== 0n) return v;
  }
}

function len8(b: Uint8Array): Uint8Array {
  const out = new Uint8Array(8);
  let n = b.length;
  for (let i = 0; i < 8; i++) { out[i] = n & 0xff; n = Math.floor(n / 256); }
  return out;
}

function mul(P: typeof POINT_M, k: bigint): typeof POINT_M {
  return k === 0n ? Point.ZERO : P.multiply(k);
}

function decodePoint(b: Uint8Array): typeof POINT_M {
  if (b.length !== 65 || b[0] !== 4) throw new Error('punto inválido');
  const P = Point.fromBytes(b); // comprueba que está en la curva
  P.assertValidity();
  return P;
}

export interface SpakeResult {
  /** Mensaje propio (T si es el cliente, S si es la TV). */
  msg: Uint8Array;
  confirmA: Uint8Array;
  confirmB: Uint8Array;
  pairingKey: Uint8Array;
}

/** Lado TV (B): recibe T del cliente y calcula S, cB y el secreto. */
export function spakeTv(code: string, idClient: string, idTv: string, T: Uint8Array, y: bigint): SpakeResult {
  const w = pinScalar(code);
  const pT = decodePoint(T);
  const S = Point.BASE.multiply(y).add(mul(POINT_N, w));
  const K = pT.subtract(mul(POINT_M, w)).multiply(y);
  return finish(idClient, idTv, T, S.toBytes(false), K, w, false);
}

/** Lado cliente (A): calcula T con x; después, con S de la TV, la clave. */
export function spakeClientMessage(code: string, x: bigint): Uint8Array {
  return Point.BASE.multiply(x).add(mul(POINT_M, pinScalar(code))).toBytes(false);
}

export function spakeClientFinish(code: string, idClient: string, idTv: string, x: bigint, S: Uint8Array): SpakeResult {
  const w = pinScalar(code);
  const T = spakeClientMessage(code, x);
  const K = decodePoint(S).subtract(mul(POINT_N, w)).multiply(x);
  return finish(idClient, idTv, T, S, K, w, true);
}

function finish(idA: string, idB: string, T: Uint8Array, S: Uint8Array, K: typeof POINT_M, w: bigint, client: boolean): SpakeResult {
  if (K.is0()) throw new Error('K en el infinito');
  const A = enc.encode(idA);
  const B = enc.encode(idB);
  const Kb = K.toBytes(false);
  const wb = bigIntTo32(w);
  const TT = concat(len8(A), A, len8(B), B, len8(T), T, len8(S), S, len8(Kb), Kb, len8(wb), wb);
  const H = sha256(TT);
  const Ke = H.slice(0, 16);
  const Ka = H.slice(16, 32);
  const kc = hkdf(sha256, Ka, new Uint8Array(0), enc.encode('ConfirmationKeys'), 32);
  return {
    msg: client ? T : S,
    confirmA: hmac(sha256, kc.slice(0, 16), TT),
    confirmB: hmac(sha256, kc.slice(16, 32), TT),
    pairingKey: hkdf(sha256, Ke, new Uint8Array(0), enc.encode('ondara/connect/1 pairing key'), 32),
  };
}

function lp(b: Uint8Array): Uint8Array {
  const n = b.length;
  return concat(new Uint8Array([(n >>> 24) & 0xff, (n >>> 16) & 0xff, (n >>> 8) & 0xff, n & 0xff]), b);
}

export function authProof(key: Uint8Array, side: 'phone' | 'tv', idTv: string, idClient: string, nonceTv: Uint8Array, nonceClient: Uint8Array): Uint8Array {
  return hmac(sha256, key, concat(
    lp(enc.encode('ondara/connect/1 auth ' + side)), lp(enc.encode(idTv)), lp(enc.encode(idClient)), lp(nonceTv), lp(nonceClient),
  ));
}

export function sessionKeys(key: Uint8Array, nonceTv: Uint8Array, nonceClient: Uint8Array): { clientToTv: Uint8Array; tvToClient: Uint8Array } {
  const okm = hkdf(sha256, key, concat(nonceTv, nonceClient), enc.encode('ondara/connect/1 session'), 64);
  return { clientToTv: okm.slice(0, 32), tvToClient: okm.slice(32, 64) };
}

export const FRAME_AAD = enc.encode('ondara/connect/1');

/** nonce de AES-GCM: 4 bytes a cero ‖ seq en 8 bytes big-endian. */
export function frameNonce(seq: number): Uint8Array {
  const out = new Uint8Array(12);
  let s = seq;
  for (let i = 11; i >= 4; i--) { out[i] = s % 256; s = Math.floor(s / 256); }
  return out;
}
