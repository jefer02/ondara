import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createCipheriv } from 'node:crypto';
import { checkVectors } from '../shared/connect/vectors';

const seal = (key: Uint8Array, nonce: Uint8Array, aad: Uint8Array, plain: Uint8Array) => {
  const c = createCipheriv('aes-256-gcm', key, nonce);
  c.setAAD(aad);
  return new Uint8Array(Buffer.concat([c.update(plain), c.final(), c.getAuthTag()]));
};

test('Ondara Connect: los vectores de PROTOCOLO.md cuadran', async () => {
  const results = await checkVectors(seal);
  for (const r of results) assert.ok(r.ok, `${r.name}: ${r.got ?? ''}`);
  assert.equal(results.length, 17);
});
