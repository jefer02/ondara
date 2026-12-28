// Se ejecuta con el Node del servicio de webOS (12.21 en webOS 22): los vectores deben cuadrar también allí.
import '../../service/lib/polyfills';
import { createCipheriv } from 'crypto';
import { checkVectors } from '../../shared/connect/vectors';

const seal = (key: Uint8Array, nonce: Uint8Array, aad: Uint8Array, plain: Uint8Array) => {
  const c = createCipheriv('aes-256-gcm', Buffer.from(key), Buffer.from(nonce));
  c.setAAD(Buffer.from(aad));
  return new Uint8Array(Buffer.concat([c.update(Buffer.from(plain)), c.final(), c.getAuthTag()]));
};

checkVectors(seal).then((r) => {
  const bad = r.filter((x) => !x.ok);
  console.log(`[${process.version}] vectores Ondara Connect: ${r.length - bad.length}/${r.length}`);
  for (const b of bad) console.log('  FALLA', b.name, b.got);
  process.exit(bad.length ? 1 : 0);
}).catch((e) => { console.log(`[${process.version}] ERROR`, e && e.stack); process.exit(1); });
