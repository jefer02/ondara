import { sandboxCases } from '../sandbox-cases';

const r = sandboxCases();
const bad = r.filter((c) => !c.ok);
console.log(`[${process.version}] aislamiento del script de YouTube: ${r.length - bad.length}/${r.length}`);
for (const b of bad) console.log('  FALLA', b.name, b.detail || '');
process.exit(bad.length ? 1 : 0);
