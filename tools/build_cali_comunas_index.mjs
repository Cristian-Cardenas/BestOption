// Genera cali_comunas_index.txt con los 2 barrios más grandes (por shape_area del WFS
// oficial de IDESC) por comuna. Se cruzan con los nombres del asset cali_barrios_index.txt.
// Uso:
//   node tools/build_cali_comunas_index.mjs [out]
import fs from 'node:fs';

const outPath = process.argv[2] || 'android/app/src/main/assets/cali_comunas_index.txt';
const assetPath = 'android/app/src/main/assets/cali_barrios_index.txt';
const wfsUrl =
  'http://ws-idesc.cali.gov.co/geoserver/dapm/ows?service=WFS&version=2.0.0&request=GetFeature' +
  '&typeNames=dapm%3Apdt_dpa_barrios_sectores&outputFormat=application/json';

const norm = s => (s || '')
  .normalize('NFD').replace(/[\u0300-\u036f]/g, '')
  .toUpperCase().replace(/[^A-Z0-9]+/g, ' ').trim();

// Nombres de barrio del asset, por comuna (para que el resultado use los mismos nombres).
const assetNames = new Map();
for (const line of fs.readFileSync(assetPath, 'utf8').split(/\r?\n/)) {
  const m = line.match(/^B\|([^|]+)\|([^|]+)/);
  if (!m) continue;
  const key = norm(m[1]);
  if (!assetNames.has(key)) assetNames.set(key, { name: m[1], comuna: m[2] });
}

const res = await fetch(wfsUrl);
if (!res.ok) throw new Error('WFS status ' + res.status);
const barrios = await res.json();

// Suma de shape_area por (comuna, nombre normalizado del asset).
const byComuna = new Map();
for (const f of barrios.features) {
  const comuna = f.properties.barcomuna;
  if (!comuna) continue;
  const n = norm(f.properties.barnombre);
  const asset = assetNames.get(n);
  const name = asset ? asset.name : f.properties.barnombre;
  const area = Number(f.properties.shape_area) || 0;
  const key = `${comuna}|${norm(name)}`;
  if (!byComuna.has(key)) byComuna.set(key, { comuna, name, area: 0 });
  byComuna.get(key).area += area;
}

// Top 2 por comuna.
const top = new Map();
for (const v of byComuna.values()) {
  if (!top.has(v.comuna)) top.set(v.comuna, []);
  top.get(v.comuna).push(v);
}
for (const list of top.values()) list.sort((a, b) => b.area - a.area);

const rows = [];
const comunas = [...top.keys()].sort();
for (const comuna of comunas) {
  const list = top.get(comuna);
  const b1 = list[0]?.name || '';
  const b2 = list[1]?.name || '';
  if (!b1) continue;
  rows.push(`C|${comuna}|${b1}|${b2}`);
}

const out = [
  '# Barrios mas grandes por comuna (2 por comuna, por shape_area del WFS IDESC).',
  '# Fuente: cali_barrios_index.txt + WFS dapm:pdt_dpa_barrios_sectores.',
  ...rows,
].join('\n') + '\n';

fs.writeFileSync(outPath, out, 'utf8');
console.log(JSON.stringify({ outPath, comunas: rows.length, sample: rows.slice(0, 5) }, null, 2));
