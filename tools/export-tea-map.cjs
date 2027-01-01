const { execFileSync } = require('node:child_process');
const { readFileSync, writeFileSync } = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

// Copies the site's tea map into the app, so the app can show it offline.
// With --check it writes nothing and fails when the copy is out of date.
const args = process.argv.slice(2);
const check = args.includes('--check');
const site = args.find(arg => !arg.startsWith('--')) || path.join(__dirname, '../../tea-taste-frontend');
const out = path.join(__dirname, '../app/src/main/assets/tea-map.json');
const source = file => execFileSync('git', ['-C', site, 'show', 'main:src/' + file], { encoding: 'utf8', maxBuffer: 1 << 24 });
const evaluated = (code, result) => vm.runInNewContext(code + '\n;(' + result + ')', {}, { timeout: 1000 });
const plain = code => code.replace(/^export default .*$/gm, '').replace(/^export (?=const )/gm, '');

const screen = source('components/TeaMap.jsx');
const declared = name => {
  const found = screen.match(new RegExp('^const ' + name + ' = (?:\'.*\';|[[{][\\s\\S]*?^[\\]}];)', 'm'));
  if (!found) throw Error('Site map changed: ' + name);
  return found[0];
};
const { world, regions, types, home } = evaluated(
  ['WORLD', 'REGIONS', 'TYPES', 'HOME'].map(declared).join('\n'),
  '{ world: WORLD, regions: REGIONS, types: TYPES, home: HOME }',
);
const teas = evaluated(plain(source('utils/teaPlaces.js')), 'teaPlaces');
const names = evaluated(plain(source('utils/teaTypes.js')), 'teaTypeSlugs');
const messages = evaluated(plain(source('i18n/messages.js')), 'messages');
const layout = source('utils/mapLayout.js').match(/^export const DETAIL = (\d+);$/m);
if (!layout) throw Error('Site map changed: DETAIL');

const json = JSON.stringify({
  detail: Number(layout[1]),
  world,
  regions: regions.map(([id, [west, south, east, north]]) => ({ id, west, south, east, north })),
  types: types.map(([slug, glyph]) => {
    const { ru, en, zh } = names.find(type => type.slug === slug);
    return { slug, glyph, ru, en, zh };
  }),
  home,
  labels: Object.fromEntries(Object.entries(messages).map(([locale, texts]) =>
    [locale, Object.fromEntries(Object.entries(texts).filter(([key]) => key.startsWith('map.')))])),
  teas,
  outline: JSON.parse(source('utils/mapOutline.json')),
}, null, 1) + '\n';
if (check && readFileSync(out, 'utf8').replace(/\r\n/g, '\n') !== json) {
  throw Error('Bundled tea-map.json differs from the site, run node tools/export-tea-map.cjs');
}
if (!check) writeFileSync(out, json);
console.log('Tea map ' + (check ? 'matches' : 'copied from') + ' the site: ' + teas.length + ' teas');
