// Genera cali_zonas_index.txt a partir de cali_barrios_index.txt asignando
// cada barrio a una zona según la comuna del asset (mapeo acordado con el
// dueño del proyecto, no oficial IDESC: la ciudad la partimos como mejor nos
// funciona para el overlay).
// Uso:
//   node tools/build_cali_zonas_index.mjs [asset] [out]
import fs from 'node:fs';

const assetPath = process.argv[2] || 'android/app/src/main/assets/cali_barrios_index.txt';
const outPath = process.argv[3] || 'android/app/src/main/assets/cali_zonas_index.txt';

// Mapa acordado: comuna -> zona.
const COMUNA_ZONE = new Map([
  ['01', 'Occidente'],
  ['02', 'Norte'],
  ['03', 'Centro histórico'],
  ['04', 'Norte'],
  ['05', 'Norte'],
  ['06', 'Norte'],
  ['07', 'Oriente'],
  ['08', 'Centro geográfico'],
  ['09', 'Centro histórico'],
  ['10', 'Centro geográfico'],
  ['11', 'Centro geográfico'],
  ['12', 'Centro geográfico'],
  ['13', 'Oriente'],
  ['14', 'Oriente'],
  ['15', 'Oriente'],
  ['16', 'Oriente'],
  ['17', 'Sur'],
  ['18', 'Occidente'],
  ['19', 'Centro geográfico'],
  ['20', 'Sur'],
  ['21', 'Oriente'],
  ['22', 'Sur'],
]);

const lines = fs.readFileSync(assetPath, 'utf8').split(/\r?\n/);
const rows = [];
let missing = 0;
for (const line of lines) {
  const m = line.match(/^B\|([^|]+)\|([^|]+)/);
  if (!m) continue;
  const zona = COMUNA_ZONE.get(m[2]);
  if (!zona) { missing++; continue; }
  rows.push(`Z|${m[1]}|${zona}`);
}
for (const [comuna, zona] of COMUNA_ZONE) {
  rows.push(`C|${comuna}|${zona}`);
}

const out = [
  '# Índice de zonas de Cali por barrio (mapa comuna -> zona acordado con el dueño del proyecto).',
  '# Fuente de barrios: cali_barrios_index.txt (B|barrio|comuna).',
  '# Fiabilidad: aproximación pragmática por comuna, no oficial IDESC.',
  ...rows,
].join('\n') + '\n';

fs.writeFileSync(outPath, out, 'utf8');
console.log(JSON.stringify({
  assetPath,
  outPath,
  barriosMapeados: rows.filter(r => r.startsWith('Z|')).length,
  comunasMapeadas: rows.filter(r => r.startsWith('C|')).length,
  sinComunaConocida: missing,
  zonas: [...new Set(rows.map(r => r.split('|')[2]))].sort(),
}, null, 2));
