import { test } from 'node:test';
import assert from 'node:assert/strict';
import { sandboxCases } from './sandbox-cases';

test('el script de descifrado de YouTube corre aislado', () => {
  for (const c of sandboxCases()) assert.ok(c.ok, `${c.name} ${c.detail ?? ''}`);
});
