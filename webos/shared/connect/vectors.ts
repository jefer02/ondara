// Vectores de docs/connect/PROTOCOLO.md (§4 y §5). Los usan las pruebas del PC y la app de la fase 0 en la TV.
import { sha256 } from '@noble/hashes/sha2.js';
import {
  authProof, bytesToHex, concat, equalBytes, FRAME_AAD, frameNonce, hexToBytes, pinScalar, sessionKeys,
  spakeClientFinish, spakeClientMessage, spakeTv,
} from './crypto';

export const V = {
  code: '123456',
  A: '0123456789abcdef0123456789abcdef',
  B: 'fedcba9876543210fedcba9876543210',
  w: '0e0fbd1eb3d87b1e91924c3280b9344d45b4859396041cd949cc3c517be580de',
  x: '2d711642b726b04401627ca9fbac32f5c8530fb1903cc4db02258717921a4881',
  y: 'a1fce4363854ff888cff4b8e7875d600c2682390412a8cf79b37d0b11148b0fa',
  T: '04f043d73c0afe51bd9aa2490f883b4a0eb0a7df55bcfb657ce6d860aad0add81e0651fda1833cf3eab64c2dc0c4b08d59f27c43c190cb664590e4546f5bdf2a84',
  S: '0422ddb1c967009e121003d1550f30a79c6421a43aaba59005f8f8b944a26aa5196df718dfc28ed3974793e5a35e4766fd381d45ff09abbe6647a30563847011e9',
  cA: '2561479949e8c494fa68b8560a1f0aafcf241ecfe5f086a9bd287c6fe67c9ee9',
  cB: '765c39d23b4d1ba23470b675b76162876747df417926de2e8404823d5b73087c',
  Kpair: '83e4c9d92eb26eeb6ceca43c6aa933c29affb3e83ced5d5cbc345e67b5ffab82',
  proofClient: '40489b60c152acbfac8ba9cb4e7bc99d548f664b68ee4493dcaa3a19f187969d',
  proofTv: '82518c25108ceb5e294936c090509d654e2f093736bfa20792a1b93fc293fe79',
  c2t: 'c738963470e09c81e186e527172dd21a2027eb74ac3f02188bd37a7477d06bad',
  t2c: 'f9111161fc594e206f742be392e33044561fc96e44b1585ba3ed89b922fbd9b3',
  frame0: '0000000000000000d985bebe2cc46435ca300b04e3839857aba984f7a140a9f7bdeef4eadf3d8bfdddabcadb',
};

export type AesGcmSeal = (key: Uint8Array, nonce: Uint8Array, aad: Uint8Array, plain: Uint8Array) => Uint8Array | Promise<Uint8Array>;

export interface VectorCheck { name: string; ok: boolean; got?: string }

const range = (from: number, n: number) => Uint8Array.from({ length: n }, (_, i) => from + i);

/** Comprueba todos los vectores. `seal` es AES-256-GCM del entorno (Node crypto o Web Crypto); devuelve cifrado ‖ etiqueta. */
export async function checkVectors(seal?: AesGcmSeal): Promise<VectorCheck[]> {
  const out: VectorCheck[] = [];
  const check = (name: string, got: Uint8Array | string, want: string) => {
    const g = typeof got === 'string' ? got : bytesToHex(got);
    out.push({ name, ok: g === want, got: g === want ? undefined : g });
  };
  const n = BigInt('0xffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551');
  const x = BigInt('0x' + bytesToHex(sha256(new TextEncoder().encode('x')))) % n;
  const y = BigInt('0x' + bytesToHex(sha256(new TextEncoder().encode('y')))) % n;
  check('x', x.toString(16).padStart(64, '0'), V.x);
  check('y', y.toString(16).padStart(64, '0'), V.y);
  check('w', pinScalar(V.code).toString(16).padStart(64, '0'), V.w);
  const T = spakeClientMessage(V.code, x);
  check('T', T, V.T);
  const tv = spakeTv(V.code, V.A, V.B, T, y);
  check('S', tv.msg, V.S);
  check('cA (TV)', tv.confirmA, V.cA);
  check('cB (TV)', tv.confirmB, V.cB);
  check('K_pair (TV)', tv.pairingKey, V.Kpair);
  const cl = spakeClientFinish(V.code, V.A, V.B, x, tv.msg);
  check('K_pair (cliente)', cl.pairingKey, V.Kpair);
  out.push({ name: 'cB cliente = TV', ok: equalBytes(cl.confirmB, tv.confirmB) });
  // Código equivocado: la confirmación no cuadra.
  const wrong = spakeClientFinish('654321', V.A, V.B, x, tv.msg);
  out.push({ name: 'código erróneo rechazado', ok: !equalBytes(wrong.confirmB, tv.confirmB) });
  // Punto fuera de la curva rechazado.
  let rejected = false;
  try { spakeTv(V.code, V.A, V.B, concat(new Uint8Array([4]), new Uint8Array(64).fill(1)), y); } catch { rejected = true; }
  out.push({ name: 'punto fuera de la curva rechazado', ok: rejected });
  const K = hexToBytes(V.Kpair);
  const nTv = range(0x00, 32);
  const nCl = range(0x20, 32);
  check('proof_cliente', authProof(K, 'phone', V.B, V.A, nTv, nCl), V.proofClient);
  check('proof_TV', authProof(K, 'tv', V.B, V.A, nTv, nCl), V.proofTv);
  const keys = sessionKeys(K, nTv, nCl);
  check('clave cliente→TV', keys.clientToTv, V.c2t);
  check('clave TV→cliente', keys.tvToClient, V.t2c);
  if (seal) {
    const sealed = await seal(keys.clientToTv, frameNonce(0), FRAME_AAD, new TextEncoder().encode('{"t":"play","ref":1}'));
    check('trama 0 (AES-256-GCM)', concat(new Uint8Array(8), sealed), V.frame0);
  }
  return out;
}
