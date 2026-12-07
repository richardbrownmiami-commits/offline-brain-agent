#!/usr/bin/env node
// CI check for script handlers: loads the exact PRELUDE/EPILOGUE from ScriptEngine.kt, runs every
// handler in scripts/manifest.json against a fake host, and verifies the manifest hashes.
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const root = path.resolve(__dirname, '..');
const kt = fs.readFileSync(path.resolve(root, '../app/src/main/java/com/cue/offlinebrain/script/ScriptEngine.kt'), 'utf8');
const prelude = /PRELUDE = """([\s\S]*?)"""/.exec(kt)[1];
const epilogue = /EPILOGUE = """([\s\S]*?)"""/.exec(kt)[1].trim().replace(/^;/, '');
const manifest = JSON.parse(fs.readFileSync(path.join(root, 'manifest.json'), 'utf8'));
let failures = 0;
function check(name, ok, detail) {
  console.log((ok ? 'PASS ' : 'FAIL ') + name + (ok ? '' : ' :: ' + detail));
  if (!ok) failures++;
}
function run(file, input, host) {
  const src = fs.readFileSync(path.join(root, file), 'utf8');
  const fn = new Function('__host', '__input', prelude + '\n' + src + '\nreturn ' + epilogue);
  return JSON.parse(fn(host, JSON.stringify(input)));
}
function host(handlers) {
  return (name, arg) => {
    try {
      const value = handlers[name] ? handlers[name](JSON.parse(arg)) : null;
      return JSON.stringify({ ok: true, value: value === undefined ? null : value });
    } catch (e) { return JSON.stringify({ ok: false, error: String(e.message) }); }
  };
}
function input(text, extra) {
  const body = text.toLowerCase().replace(/[^\p{L}\p{N}'\s]/gu, ' ').replace(/\s+/g, ' ').trim();
  return Object.assign({ text, body, words: body.split(' '), values: [], concepts: [], operators: [], time: null, form: 'question' }, extra || {});
}

for (const h of manifest.handlers) {
  const digest = crypto.createHash('sha256').update(fs.readFileSync(path.join(root, h.file))).digest('hex');
  check(`${h.id} sha256 matches manifest`, digest === h.sha256, `manifest ${h.sha256} file ${digest}; run scripts/tools/update_manifest.py`);
}

// busiest_hour
{
  let seen;
  const r = run('busiest_hour.js', input('what time do I get most WhatsApp notifications last week', {
    values: [{ dataset: 'events', column: 'app', value: 'WhatsApp', matched: 'whatsapp' }],
    concepts: ['notifications'], time: { from: 1, to: 2, label: 'last week' }
  }), host({ query: (q) => { seen = q; return { groups: [{ value: '21:00', count: 40 }, { value: '09:00', count: 31 }] }; }, now: () => 0 }));
  check('busiest_hour groups by hour', seen && seen.groupBy === 'hour', JSON.stringify(seen));
  check('busiest_hour filters app and time', seen && seen.where.app === 'WhatsApp' && seen.from === 1 && seen.to === 2, JSON.stringify(seen));
  check('busiest_hour answer', r.handled && r.text.startsWith('Your busiest hour is 21:00 with 40 items (last week)'), r.text);
  const d = run('busiest_hour.js', input('which day do I get the most calls', { concepts: ['calls'] }),
    host({ query: (q) => { seen = q; return { groups: [{ value: 'Monday', count: 9 }] }; } }));
  check('busiest_hour weekday + calls', seen.groupBy === 'weekday' && seen.where.source === 'Calls' && d.text.includes('Monday'), JSON.stringify(seen) + d.text);
  const e = run('busiest_hour.js', input('what time do I get most notifications'), host({ query: () => ({ groups: [] }) }));
  check('busiest_hour empty result', e.handled && e.text.startsWith('Nothing matched'), e.text);
}

// web_search
{
  const urls = [];
  const r = run('web_search.js', input('web search Ada Lovelace?'), host({
    fetch: (u) => { urls.push(u); return u.includes('duckduckgo') ? JSON.stringify({ AbstractText: 'Ada Lovelace was an English mathematician.', AbstractURL: 'https://en.wikipedia.org/wiki/Ada_Lovelace' }) : '{}'; }
  }));
  check('web_search strips command words', urls[0].endsWith('q=Ada%20Lovelace'), urls[0]);
  check('web_search answer with source', r.handled && r.text.includes('English mathematician') && r.text.includes('Source: https://'), r.text);
  const w = run('web_search.js', input('who won the 2026 world cup'), host({
    fetch: (u) => u.includes('duckduckgo') ? JSON.stringify({ AbstractText: '', RelatedTopics: [] }) : JSON.stringify({ query: { search: [{ title: '2026 FIFA World Cup', snippet: 'The <b>2026</b> cup' }] } })
  }));
  check('web_search wikipedia fallback strips html', w.handled && w.text.includes('2026 FIFA World Cup: The 2026 cup'), w.text);
  const n = run('web_search.js', input('zzzz qqqq'), host({ fetch: () => '{}' }));
  check('web_search nothing found is not handled', n.handled === false, JSON.stringify(n));
  const err = (() => { try { run('web_search.js', input('x y'), host({ fetch: () => { throw new Error('this script is not allowed to use the network'); } })); return null; } catch (e) { return e.message; } })();
  check('host errors surface as JS errors', err === 'this script is not allowed to use the network', String(err));
}

if (failures) { console.error(failures + ' script check(s) failed'); process.exit(1); }
console.log('All script checks passed');
