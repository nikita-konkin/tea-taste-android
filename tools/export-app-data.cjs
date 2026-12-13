const { execFileSync } = require('node:child_process');
const { mkdirSync, readFileSync, writeFileSync } = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const args = process.argv.slice(2);
const repo = args.find(arg => !arg.startsWith('--')) || path.join(__dirname, '../../tea-taste-api');
const check = args.includes('--check');
const git = (...args) => execFileSync('git', ['-C', repo, ...args], { encoding: 'utf8' });
const out = path.join(__dirname, '../app/src/main/assets/site-form.json');
const bundled = check ? readFileSync(out, 'utf8').replace(/\r\n/g, '\n') : null;
const ref = args.find(arg => arg.startsWith('--ref='))?.slice('--ref='.length)
  || (check ? JSON.parse(bundled).sourceCommit : 'main');
const commit = git('rev-parse', '--verify', '--end-of-options', ref + '^{commit}').trim();
const atCommit = file => git('show', commit + ':' + file);
const source = name => atCommit('utils/' + name);
const exportsByName = {};
const dependencies = new Set(['teaTypes', 'options', 'locale', 'messages']);
function load(name, extra = '') {
  if (!exportsByName[name]) {
    const module = {exports: {}};
    const requireLocal = spec => {
      const key = spec.slice(2);
      if (!spec.startsWith('./') || !dependencies.has(key)) throw Error(spec);
      return load(key);
    };
    vm.runInNewContext(source(name + '.js') + extra, {
      module, require: requireLocal, process: {env: {}},
    }, {filename: name, timeout: 1000});
    exportsByName[name] = module.exports;
  }
  return exportsByName[name];
}

function tree(kind) {
  const title = kind[0].toUpperCase() + kind.slice(1);
  const raw = source('seed' + title + 'Data.jsx');
  const start = raw.indexOf('\nconst ' + kind + 'Category =');
  const end = raw.indexOf('\nmongoose.connect(');
  if (start < 0 || end < 0) throw Error('Seeder layout changed: ' + kind);
  const additions = raw.split(/\r?\n/).filter(line =>
    new RegExp('^\\s*' + kind + '(Subcategory|Descriptors)\\[.+\\]\\.push\\(').test(line));
  // Evaluate declarations and seed additions only, without importing database code.
  const body = raw.slice(start, end) + '\n' + additions.join('\n') + '\n' +
    kind + 'Category.map(category => ({category, subcategories: ' +
    kind + 'Subcategory[category].map(name => ({name, descriptors: ' +
    kind + 'Descriptors[name] || []}))}))';
  return vm.runInNewContext(body, {}, {timeout: 1000});
}


// Read the first (create) schema for each route. Stop at the next Joi field
// so the brewingTime regex can span its three source lines.
function limits(route, keys) {
  const file = atCommit('routes/' + route + '.js');
  return Object.fromEntries(keys.map(key => {
    const tokens = file.match(new RegExp('^\\s*' + key + ': Joi\\.(string|number)\\(\\)([^\\n]*)(?:\\r?\\n\\s*(/[^\\r\\n]+/),)?', 'm'));
    if (!tokens) throw Error('Missing validator for ' + key);
    const [, type, chain, pattern] = tokens;
    const rules = { type };
    for (const qualifier of ['min', 'max', 'precision']) {
      const value = chain.match(new RegExp('\\.' + qualifier + '\\((\\d+)\\)'));
      if (value) rules[qualifier] = Number(value[1]);
    }
    if (chain.includes('.integer()')) rules.integer = true;
    if (pattern) rules.pattern = pattern.slice(1, -1);
    if (chain.includes('.regex(') && !pattern) throw Error('Missing regex for ' + key);
    return [key, rules];
  }));
}

const fieldLabels = {
  nameRU: null,
  country: 'tasting.country',
  shop: 'tasting.shop',
  weight: 'tasting.weight',
  type: null,
  water: 'tasting.water',
  volume: 'tasting.volume',
  temperature: 'tasting.temperature',
  price: 'tasting.price',
  brewingtype: 'tasting.brewingMethod',
  teaware: 'tasting.teaware',
  dryAromaDescription: 'tasting.dryAromaNotes',
  description: 'tasting.generalDescription',
  averageRating: null,
};

const options = load('options');
const teaTypes = load('teaTypes');
const meta = load('formMeta');
const keys = new Set([...Object.values(fieldLabels), 'tasting.dryAroma', 'tasting.steep',
  'tasting.steepTime', 'tasting.aroma', 'tasting.taste', 'unit.gram', 'unit.ml']);
const labels = Object.fromEntries(Object.entries(load('messages').messages).map(([locale, messages]) =>
  [locale, Object.fromEntries(Object.entries(messages).filter(([key]) => keys.has(key)))]));
const bundling = {
  sourceCommit: commit,
  teaTypes: teaTypes.teaTypeSlugs,
  options: { country: options.COUNTRIES, teaware: options.TEAWARE, brewingtype: options.BREWING },
  descriptors: { translations: load('descriptors').DESCRIPTORS, aromas: tree('aroma'), tastes: tree('taste') },
  fields: limits('teaforms', Object.keys(fieldLabels)),
  brewingFields: limits('brewings', ['brewingTime', 'brewingRating', 'description']),
  aromaFields: limits('aromas', ['aromaStage1', 'aromaStage2', 'aromaStage3']),
  tasteFields: limits('tastes', ['tasteStage1', 'tasteStage2', 'tasteStage3']),
  fieldLabels,
  labels,
  formMeta: {
    origin: meta.ORIGIN,
    logic: Object.fromEntries(Object.entries(meta).filter(([, value]) =>
      typeof value === 'function').map(([key, value]) => [key, String(value)])),
  },
};
const json = JSON.stringify(bundling, null, 2) + '\n';
if (check) {
  if (bundled !== json) {
    throw Error('Bundled site-form.json differs from API commit ' + commit);
  }
} else {
  mkdirSync(path.dirname(out), { recursive: true });
  writeFileSync(out, json);
}
console.log('TeaForm dictionaries ' + (check ? 'verified against' : 'generated from') + ' API commit ' + commit);
