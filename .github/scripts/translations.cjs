// How much of the app each language covers, what one of them still lacks, and what is wrong in any.
//   node .github/scripts/translations.cjs           every language, as a Markdown table
//   node .github/scripts/translations.cjs pt-BR     the entries that language lacks, in English
//   node .github/scripts/translations.cjs --check   what Android or the app would trip over; exits 1
// The app's build works out the same percent, for its language list: keep the two in step.

const { existsSync, readdirSync, readFileSync } = require('node:fs');
const { join, resolve } = require('node:path');
const { isTranslation } = require('./pr-size.cjs');

const root = resolve(__dirname, '../..');
const MODULES = ['app', 'player'];
const TYPES = ['string', 'plurals', 'string-array'];
const QUANTITIES = ['zero', 'one', 'two', 'few', 'many', 'other'];
// What else Android accepts directly under <resources>.
const OTHER_ELEMENTS = [
  'item', 'array', 'integer-array', 'integer', 'bool', 'color', 'dimen', 'fraction', 'drawable', 'style', 'attr',
  'declare-styleable', 'id', 'public', 'public-group', 'java-symbol', 'add-resource', 'overlayable', 'macro', 'skip',
  'eat-comment',
];
// The other things a values folder can be named for.
const OTHER_QUALIFIERS = /^(?:mcc\d+|mnc\d+|ld(?:rtl|ltr)|(?:sw|w|h)\d+dp|small|normal|large|xlarge|(?:not)?long|(?:not)?round|(?:no)?widecg|(?:high|low)dr|port|land|car|desk|television|appliance|watch|vrheadset|(?:not)?night|(?:l|m|tv|h|xh|xxh|xxxh|no|any|\d+)dpi|notouch|finger|stylus|keys(?:exposed|hidden|soft)|nokeys|qwerty|12key|nav(?:exposed|hidden)|nonav|dpad|trackball|wheel|v\d+|\d+x\d+)$/;
// Android looks these up under their old names only.
const OLD_CODES = { he: 'iw', id: 'in', yi: 'ji' };

const problems = [];
const notes = [];

const lineAt = (xml, index) => xml.slice(0, index).split('\n').length;

function decode(text) {
  return text.replace(/&(#x[0-9a-fA-F]+|#\d+|\w+)?;?/g, (whole, name) => {
    const named = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'" }[name];
    if (whole.endsWith(';') && named) return named;
    if (whole.endsWith(';') && name?.startsWith('#')) {
      const code = Number(name.replace(/^#x/, '0x').replace('#', ''));
      if (code <= 0x10ffff) return String.fromCodePoint(code);
    }
    throw new SyntaxError(`"${whole}" is not an XML entity; a plain & is written &amp;`);
  });
}

// A small XML reader: elements with their attributes, text, and where each began.
function parseXml(xml) {
  const token = /<!--[\s\S]*?-->|<!\[CDATA\[([\s\S]*?)\]\]>|<\?[\s\S]*?\?>|<!DOCTYPE[^>]*>|<(\/?)([^\s/<>!?"'=]+)((?:\s+[^\s=/<>]+\s*=\s*(?:"[^"<]*"|'[^'<]*'))*)\s*(\/?)>|([^<]+)|(<)/g;
  const top = { name: '', children: [] };
  const open = [top];
  for (let match; (match = token.exec(xml));) {
    const [whole, cdata, closing, name, attributes, empty, text, stray] = match;
    const parent = open.at(-1);
    const fail = message => {
      throw Object.assign(new SyntaxError(message), { line: lineAt(xml, match.index) });
    };
    try {
      if (stray) {
        fail('this "<" starts no tag, or the tag is broken; in text write &lt;');
      } else if (whole.startsWith('<!--')) {
        if (/--|-$/.test(whole.slice(4, -3))) fail('a comment cannot hold "--"');
        parent.children.push({ comment: true, start: match.index, end: token.lastIndex });
      } else if (cdata !== undefined || text !== undefined) {
        parent.children.push({ text: cdata ?? decode(text), start: match.index, end: token.lastIndex });
      } else if (closing) {
        if (parent.name !== name) fail(`</${name}> closes nothing that is open`);
        open.pop().end = token.lastIndex;
      } else if (name) {
        const element = { name, attributes: {}, children: [], start: match.index, end: token.lastIndex };
        for (const [, key, double, single] of attributes.matchAll(/([^\s=]+)\s*=\s*(?:"([^"]*)"|'([^']*)')/g)) {
          element.attributes[key] = decode(double ?? single);
        }
        parent.children.push(element);
        if (!empty) open.push(element);
      }
    } catch (error) {
      error.line ??= lineAt(xml, match.index);
      throw error;
    }
  }
  if (open.length > 1) {
    throw Object.assign(new SyntaxError(`<${open.at(-1).name}> is never closed`), { line: lineAt(xml, open.at(-1).start) });
  }
  return top;
}

const textOf = node => node.text ?? (node.children ?? []).map(textOf).join('');

// What Android makes of quotes and apostrophes: one pair around the whole text is fine.
function quoteProblem(text) {
  const marks = [...text.trim().matchAll(/\\[\s\S]|["']/g)].filter(([mark]) => mark[0] !== '\\');
  const quotes = marks.filter(([mark]) => mark === '"');
  if (quotes.length === 2 && quotes[0].index === 0 && quotes[1].index === text.trim().length - 1) return;
  if (quotes.length) return 'a " Android will drop: write \\" for a quote mark that shows';
  if (marks.length) return "an unescaped ': write \\'";
}

function escapeProblem(text) {
  const escapes = [...text.matchAll(/\\(?:u([0-9a-fA-F]{0,4})|[\s\S])/g)];
  if (escapes.some(([, hex]) => hex?.length < 4)) return 'a broken \\u escape: it takes four hex digits, like \\u2019';
}

// What aapt2 reads as a pointer to another resource, and then fails to find: a text that starts
// with "?" (a "?" alone or a path like "?a/b" stays text), or with "@type/name". Quoted or escaped
// ones are text, and so is one with markup such as <b>.
const RESOURCE_TYPES = 'anim|animator|array|attr|bool|color|dimen|drawable|font|fraction|id|integer|interpolator|layout|menu|mipmap|navigation|plurals|raw|string|style|styleable|transition|xml';
const THEME_POINTER = /^\?(?:(?:[\w.]+:)?attr\/|[^/]+$)/;
const RESOURCE_POINTER = new RegExp(`^@\\+?(?:[\\w.]+:)?(?:${RESOURCE_TYPES})/`);

const styled = node => (node.children ?? []).some(child => (child.name && child.name !== 'xliff:g') || styled(child));

function pointerProblem(text) {
  // XML's white space only, as aapt2 trims it: a no-break space in front keeps a text a text.
  const trimmed = text.replace(/^[ \t\r\n]+|[ \t\r\n]+$/g, '');
  if (THEME_POINTER.test(trimmed)) return 'a ? at the start, which Android reads as a theme attribute: write \\?';
  if (RESOURCE_POINTER.test(trimmed)) return 'an @ at the start, which Android reads as another resource: write \\@';
}

// The strings files of one values folder. Keyed by type and name: a <string> and a <plurals> may share one.
function readFolder(module, folder, englishFiles) {
  const found = new Map();
  const dir = join(root, module, 'src/main/res', folder);
  if (!existsSync(dir)) return found;
  for (const file of readdirSync(dir).filter(name => name.endsWith('.xml')).sort()) {
    const path = `${module}/src/main/res/${folder}/${file}`;
    if (englishFiles && !englishFiles.has(file)) {
      problems.push(`${path}:1: English has no strings file of this name in ${module}`);
    }
    if (!file.startsWith('strings')) continue;
    const xml = readFileSync(join(dir, file), 'utf8').replace(/^\uFEFF/, '').replace(/\r\n?/g, '\n');
    let resources;
    try {
      resources = parseXml(xml).children.find(node => node.name === 'resources');
      if (!resources) throw Object.assign(new SyntaxError('no <resources> element'), { line: 1 });
    } catch (error) {
      if (!(error instanceof SyntaxError)) throw error;
      problems.push(`${path}:${error.line}: ${error.message}`);
      continue;
    }
    // The comments just above an entry are its translator's notes.
    let comment = null;
    let previousEnd = null;
    for (const node of resources.children) {
      if (node.comment) {
        // One on the same line as the element before it is about that one.
        if (previousEnd === null || xml.slice(previousEnd, node.start).includes('\n')) comment ??= node.start;
        continue;
      }
      if (node.name) previousEnd = node.end;
      if (TYPES.includes(node.name)) {
        const line = lineAt(xml, node.start);
        const items = node.children
          .filter(child => child.name === 'item')
          .map(child => ({ quantity: child.attributes.quantity, text: textOf(child), styled: styled(child), line: lineAt(xml, child.start) }));
        // The whole first line, unless something else stands before this on it.
        let from = comment ?? node.start;
        const lineStart = xml.lastIndexOf('\n', from) + 1;
        if (!xml.slice(lineStart, from).trim()) from = lineStart;
        const entry = {
          name: node.attributes.name,
          type: node.name,
          translatable: node.attributes.translatable !== 'false',
          formatted: node.attributes.formatted !== 'false',
          file,
          line,
          at: `${path}:${line}`,
          path,
          values: node.name === 'string' ? [{ text: textOf(node), styled: styled(node), line }] : items,
          xml: xml.slice(from, node.end),
        };
        for (const value of entry.values) {
          const pointer = value.styled ? undefined : pointerProblem(value.text);
          for (const problem of [quoteProblem(value.text), escapeProblem(value.text), pointer]) {
            if (problem) problems.push(`${path}:${value.line}: ${entry.name} has ${problem}`);
          }
        }
        if (node.name === 'plurals') {
          const quantities = items.map(item => item.quantity);
          if (!quantities.includes('other')) problems.push(`${entry.at}: ${entry.name} has no "other" form`);
          for (const item of items) {
            if (!QUANTITIES.includes(item.quantity) || quantities.indexOf(item.quantity) !== items.indexOf(item)) {
              problems.push(`${path}:${item.line}: ${entry.name} has a repeated or unknown quantity "${item.quantity}"`);
            }
          }
        }
        const key = `${entry.type} ${entry.name}`;
        if (found.has(key)) {
          problems.push(`${entry.at}: ${entry.name} is already at ${found.get(key).at}`);
        } else {
          found.set(key, entry);
        }
        comment = null;
      } else if (node.name) {
        if (!OTHER_ELEMENTS.includes(node.name)) {
          problems.push(`${path}:${lineAt(xml, node.start)}: <${node.name}> is not something a strings file can hold`);
        }
        comment = null;
      } else if (node.text.trim()) {
        const start = node.start + node.text.length - node.text.trimStart().length;
        problems.push(`${path}:${lineAt(xml, start)}: text outside any entry: "${node.text.trim().slice(0, 40)}"`);
        comment = null;
      }
    }
  }
  return found;
}

const english = new Map(MODULES.map(module => {
  const dir = join(root, module, 'src/main/res/values');
  const files = new Set(readdirSync(dir).filter(name => /^strings.*\.xml$/.test(name)));
  return [module, { files, entries: readFolder(module, 'values') }];
}));
const total = [...english.values()]
  .reduce((sum, { entries }) => sum + [...entries.values()].filter(entry => entry.translatable).length, 0);

// The placeholders in a text: argument number to conversion, as String.format counts them.
function placeholders(text) {
  const args = new Map();
  let next = 0;
  let plain = 0;
  let numbered = 0;
  let clash = false;
  const rest = text.replace(/%(?:%|n|(\d+\$)?[-#+0,(<]*\d*(?:\.\d+)?([tT][a-zA-Z]|[bBhHsScCdoxXeEfgGaA]))/g, (whole, position, conversion) => {
    if (!conversion) return '';
    if (position) numbered++;
    else plain++;
    const number = position ? parseInt(position, 10) : ++next;
    clash ||= args.has(number) && args.get(number) !== conversion;
    args.set(number, conversion);
    return '';
  });
  return { args, plain, numbered, clash, lone: rest.includes('%') };
}

const show = (number, conversion) => `%${number}$${conversion}`;

// `wanted` must all be there unless `optional` says otherwise; nothing outside `allowed` may be.
// `checked` is whether Android counts the placeholders: not with formatted="false".
// `formatted` is whether the app formats the text, so that a lone % breaks it.
function placeholderProblems(text, allowed, wanted, optional, checked, formatted, why = () => '') {
  const { args, plain, numbered, clash, lone } = placeholders(text);
  const found = [];
  if (checked && plain && numbered) {
    found.push('mixes placeholders with and without numbers: number them all');
  } else if (checked && plain > 1) {
    found.push('has two or more placeholders without numbers: write %1$s, %2$s');
  }
  for (const [number, conversion] of args) {
    if (allowed.get(number) !== conversion) found.push(`has ${show(number, conversion)}, which English does not`);
  }
  for (const [number, conversion] of wanted) {
    if (!args.has(number) && !optional(number, conversion)) {
      found.push(`lacks ${show(number, conversion)}${why(number, conversion)}`);
    }
  }
  if (clash) found.push('uses one argument as two types');
  if (formatted && lone) found.push('has a lone %: write %% for a percent sign');
  return found;
}

function pluralRules(tag) {
  const forms = new Map();
  if (!Intl.PluralRules.supportedLocalesOf(tag).length) return { forms: new Map([['other', 2]]), used: ['other'] };
  const rules = new Intl.PluralRules(tag);
  // How many whole numbers each category stands for.
  for (let n = 0; n <= 1000; n++) {
    forms.set(rules.select(n), (forms.get(rules.select(n)) ?? 0) + 1);
  }
  return { forms, used: rules.resolvedOptions().pluralCategories };
}

function checkEntry(entry, source, rules) {
  const report = (line, message) => problems.push(`${entry.path}:${line ?? entry.line}: ${entry.name} ${message}`);
  const formatted = entry.formatted && source.formatted;
  if (entry.type === 'plurals') {
    const { forms, used } = rules;
    for (const category of forms.keys()) {
      if (category !== 'other' && !entry.values.some(item => item.quantity === category)) {
        report(entry.values[0]?.line, `lacks the "${category}" form, which this language uses`);
      }
    }
    const other = placeholders(source.values.find(item => item.quantity === 'other')?.text ?? '').args;
    const all = new Map(source.values.flatMap(item => [...placeholders(item.text).args]));
    // The counted number is any %d, or else the first argument, already formatted.
    const counted = [...all.values()].includes('d') ? (number, conversion) => conversion === 'd' : number => number === 1;
    for (const item of entry.values) {
      // A form the language never picks, or one for a single number, can leave the number out.
      const optional = !used.includes(item.quantity) || forms.get(item.quantity) === 1;
      const why = (...arg) => !optional && item.quantity !== 'other' && counted(...arg)
        ? `: in this language "${item.quantity}" also covers other numbers`
        : '';
      const mayLack = (...arg) => optional && counted(...arg);
      for (const message of placeholderProblems(item.text, all, other, mayLack, entry.formatted, formatted && all.size > 0, why)) {
        report(item.line, `(${item.quantity}) ${message}`);
      }
    }
    return;
  }
  if (entry.values.length !== source.values.length) {
    report(entry.values[0]?.line, `has ${entry.values.length} items, English ${source.values.length}`);
  }
  entry.values.forEach((value, index) => {
    const from = source.values[index]?.text ?? '';
    const { args } = placeholders(from);
    const formats = formatted && (args.size > 0 || from.includes('%%'));
    for (const message of placeholderProblems(value.text, args, args, () => false, entry.formatted, formats)) {
      report(value.line, message);
    }
  });
}

// values-pt-rBR is pt-BR, values-b+sr+Latn is sr-Latn.
const tagOf = qualifier => qualifier.startsWith('b+') ? qualifier.slice(2).replaceAll('+', '-') : qualifier.replace('-r', '-');

function findLanguages() {
  const languages = new Set();
  for (const module of MODULES) {
    const res = join(root, module, 'src/main/res');
    for (const folder of readdirSync(res).filter(name => name.startsWith('values-')).sort()) {
      const files = readdirSync(join(res, folder)).filter(name => name.endsWith('.xml'));
      if (!files.length) continue;
      const strings = files.some(name => name.startsWith('strings'));
      const path = `${module}/src/main/res/${folder}/${files[0]}:1`;
      const qualifier = folder.slice('values-'.length);
      if (isTranslation(`${module}/src/main/res/${folder}/`)) {
        const code = tagOf(qualifier).split('-')[0];
        if (OLD_CODES[code]) {
          problems.push(`${path}: Android looks for values-${OLD_CODES[code]}, not ${folder}`);
        } else if (qualifier.startsWith('b+') && !/^b\+[a-z]{2,3}(\+[A-Z][a-z]{3})?(\+([A-Z]{2}|\d{3}))?(\+[A-Za-z0-9]{4,8})?$/.test(qualifier)) {
          problems.push(`${path}: ${folder} is not a language folder name Android reads`);
        } else if (!strings) {
          // The build takes a language from its strings*.xml files only.
          problems.push(`${path}: ${folder} has no strings*.xml file, so the app does not take it as a language`);
        } else {
          languages.add(qualifier);
        }
        continue;
      }
      const rest = qualifier.replace(/^(?!car(?:-|$))[a-z]{2,3}(?:-r(?:[A-Z]{2}|\d{3}))?(?=-|$)|^b\+[^-]+/, '');
      if (!rest.split('-').filter(Boolean).every(part => OTHER_QUALIFIERS.test(part))) {
        problems.push(`${path}: ${folder} is not a language folder name Android reads`);
      }
    }
  }
  return [...languages].sort();
}

function read(lang) {
  const tag = tagOf(lang);
  const rules = pluralRules(tag);
  const missing = [];
  for (const [module, source] of english) {
    const own = readFolder(module, `values-${lang}`, source.files);
    for (const [key, entry] of own) {
      const original = source.entries.get(key);
      if (!original) {
        const other = TYPES.map(type => source.entries.get(`${type} ${entry.name}`)).find(Boolean);
        problems.push(other
          ? `${entry.at}: ${entry.name} is a <${entry.type}>, but a <${other.type}> in English`
          : `${entry.at}: ${entry.name} is not in English's ${module} strings; a string that is removed or renamed goes from every values-* folder in the same change`);
      } else if (!original.translatable) {
        problems.push(`${entry.at}: ${entry.name} is not to be translated`);
      } else {
        if (original.file !== entry.file) notes.push(`${entry.at}: ${entry.name} is in ${original.file} in English`);
        checkEntry(entry, original, rules);
      }
    }
    for (const [key, entry] of source.entries) {
      if (entry.translatable && !own.has(key)) missing.push({ module, entry });
    }
  }
  return {
    lang,
    tag,
    // The categories checkEntry asks a <plurals> for.
    plurals: QUANTITIES.filter(category => category === 'other' || rules.forms.has(category)),
    name: Intl.DisplayNames.supportedLocalesOf(tag).length ? new Intl.DisplayNames(tag, { type: 'language' }).of(tag) : '',
    missing,
    // Rounded down, so 100 is only ever a complete language.
    percent: Math.floor((total - missing.length) * 100 / total),
  };
}

function table(languages) {
  if (!languages.length) {
    console.log('No translations yet.');
  } else {
    console.log('| Language | Name | Percent | Translated | Missing |');
    console.log('| --- | --- | ---: | ---: | ---: |');
    for (const { lang, name, percent, missing } of languages.sort((a, b) => a.missing.length - b.missing.length)) {
      console.log(`| ${lang} | ${name} | ${percent}% | ${total - missing.length} | ${missing.length} |`);
    }
  }
  console.log(`\nOut of ${total} entries in English. \`node .github/scripts/translations.cjs <language>\` lists what one lacks.`);
  for (const [heading, lines] of [['Problems', problems], ['Notes', notes]]) {
    if (lines.length) console.log(`\n${heading}:\n\n${lines.map(line => `- \`${line.replaceAll('`', "'")}\``).join('\n')}`);
  }
}

// Every line is XML, so a whole group can be pasted between <resources> and </resources>.
function details({ lang, percent, missing, plurals }) {
  console.log(`<!-- ${lang}: ${percent}% translated, ${missing.length ? `${missing.length} of ${total} entries missing` : 'nothing missing'}. -->`);
  console.log(`<!-- plurals in ${lang} need: ${plurals.join(', ')} -->`);
  for (const [path, group] of Map.groupBy(missing, ({ entry }) => entry.path.replace('/res/values/', `/res/values-${lang}/`))) {
    const whole = existsSync(join(root, path)) ? '' : ' (no such file yet)';
    console.log(`\n<!-- ${path}: ${group.length} missing${whole} -->\n`);
    for (const { entry } of group) {
      const indent = entry.xml.match(/^[ \t]*/)[0];
      console.log(entry.xml.split('\n').map(line => `    ${line.startsWith(indent) ? line.slice(indent.length) : line}`).join('\n'));
    }
  }
}

const [argument] = process.argv.slice(2);
const languages = findLanguages();
if (!argument) {
  table(languages.map(read));
} else if (argument === '--check') {
  languages.forEach(read);
  for (const note of notes) console.log(`note: ${note}`);
  for (const problem of problems) console.log(problem);
  const count = `${problems.length} problem${problems.length === 1 ? '' : 's'}.`;
  console.log(problems.length ? count : `No problems (translations: ${languages.length}).`);
  process.exitCode = problems.length ? 1 : 0;
} else {
  const wanted = tagOf(argument.replace(/^values-/, '')).toLowerCase();
  const lang = languages.find(candidate => tagOf(candidate).toLowerCase() === wanted);
  if (lang) {
    details(read(lang));
  } else {
    console.error(`"${argument}" isn't a translation. ${languages.length ? `There are: ${languages.join(', ')}` : 'There are none yet.'}`);
    process.exitCode = 1;
  }
}
