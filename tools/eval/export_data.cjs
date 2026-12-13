const {execFileSync} = require('node:child_process');
const {mkdirSync, writeFileSync} = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const repo = process.argv[2] || 'N:/tea/tea-taste-api';
const git = (...args) => execFileSync('git', ['-C', repo, ...args], {encoding: 'utf8'});
const commit = git('rev-parse', 'main').trim();
const source = name => git('show', commit + ':utils/' + name);
const out = path.join(__dirname, 'data');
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

const aromas = tree('aroma');
const tastes = tree('taste');
const render = rows => rows.map(row => row.category + ': ' +
  row.subcategories.map(sub => sub.name).join(', ')).join('\n');
const options = load('options');
const teaTypes = load('teaTypes');
const raw = source('extractForm.js');
const first = raw.indexOf('const known =');
const last = raw.indexOf('const userText =');
if (first < 0 || last < 0) throw Error('Extraction source layout changed');
const extract = vm.runInNewContext(raw.slice(first, last) +
  '\n({schema: FORM_SCHEMA, system: systemPrompt(aroma, taste)})', {
    ...options, ...teaTypes, aroma: render(aromas), taste: render(tastes),
  }, {timeout: 1000});

const meta = load('formMeta');
mkdirSync(out, {recursive: true});
function dump(name, value) {
  writeFileSync(path.join(out, name + '.json'), JSON.stringify(value, null, 2) + '\n');
}
dump('descriptors', {translations: load('descriptors').DESCRIPTORS, aromas, tastes});
dump('options', {COUNTRIES: options.COUNTRIES, TEAWARE: options.TEAWARE, BREWING: options.BREWING});
dump('teaTypes', {labels: teaTypes.teaTypeLabels, slugs: teaTypes.teaTypeSlugs});
dump('formMeta', {
  origin: meta.ORIGIN,
  logic: Object.fromEntries(Object.entries(meta).filter(([, value]) =>
    typeof value === 'function').map(([key, value]) => [key, String(value)])),
});
dump('extractForm', {sourceCommit: commit, ...extract});
console.log('Exported API main at ' + commit);
