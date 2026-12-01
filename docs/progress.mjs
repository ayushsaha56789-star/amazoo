// Counts the ticked lines of PROGRESS.md, writes the table at its top and shows it in the window.
// "node docs/progress.mjs --check" changes nothing and fails when the table is out of date.
import { readFileSync, writeFileSync } from 'node:fs';

const file = new URL('PROGRESS.md', import.meta.url);
const text = readFileSync(file, 'utf8').replaceAll('\r\n', '\n');
const START = '<!-- table:start -->';
const END = '<!-- table:end -->';
if (!text.includes(START) || !text.includes(END)) throw new Error('PROGRESS.md has lost the marks of its table.');

const phases = [];
for (const line of text.split('\n')) {
  const head = /^## Phase (\d+): (.+)$/.exec(line);
  if (head) phases.push({ no: head[1], name: head[2], done: 0, all: 0, yours: 0 });
  const item = /^- \[([ x])\] (\*\*\(you\)\*\*)?/.exec(line);
  if (!item || !phases.length) continue;
  const phase = phases.at(-1);
  if (item[2]) phase.yours += item[1] === ' ' ? 1 : 0;
  else {
    phase.all++;
    phase.done += item[1] === 'x' ? 1 : 0;
  }
}

const sum = (key) => phases.reduce((n, p) => n + p[key], 0);
// never rounded up to 100 while a line is open
const share = (done, all) => Math.floor((100 * done) / all);
const state = (p) =>
  p.done === p.all ? (p.yours ? 'built, waits for you' : 'finished') : p.done ? 'in work' : 'not started';
const total = { no: '', name: 'Whole project', done: sum('done'), all: sum('all'), yours: sum('yours') };

const row = (cells) => `| ${cells.join(' | ')} |`;
const table = [
  row(['Phase', 'What', 'Built', 'Share', 'Waits for you', 'State']),
  row(['---', '---', '---', '---', '---', '---']),
  ...phases.map((p) => row([p.no, p.name, `${p.done} of ${p.all}`, `${share(p.done, p.all)} %`, p.yours, state(p)])),
  row(['', '**Whole project**', `${total.done} of ${total.all}`, `**${share(total.done, total.all)} %**`, total.yours, '']),
].join('\n');

const fresh = `${text.split(START)[0]}${START}\n${table}\n${END}${text.split(END)[1]}`;
if (process.argv.includes('--check')) {
  if (fresh !== text) {
    console.error('The table in docs/PROGRESS.md is out of date. Run: node docs/progress.mjs');
    process.exit(1);
  }
} else {
  if (fresh !== text) writeFileSync(file, fresh);
  console.log('\n  How far the shop is\n');
  for (const p of [...phases, total]) {
    const part = share(p.done, p.all);
    const bar = '#'.repeat(Math.floor(part / 5)).padEnd(20, '.');
    const name = `${p.no ? `${p.no}  ` : ''}${p.name}`.padEnd(40);
    console.log(`  ${name} [${bar}] ${String(part).padStart(3)} %   ${p.yours ? `${p.yours} for you` : ''}`);
  }
  console.log('\n  Every line of it is in docs\\PROGRESS.md\n');
}
