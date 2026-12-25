// node emoji-pics.mjs <frontend dir> <source html> <out dir>
// Writes <out dir>/<same name>.html with every emoji swapped for a small picture of that same emoji (drawn by Chrome,
// in <out dir>/emoji/). Why: Windows 11 draws its emoji with colour gradients, and older PDF viewers (pdf.js 2.10, as in
// the VS Code PDF add-on) give up halfway through a page that has them. A picture is drawn by every viewer.
// Check the printed PDF afterwards with pdfscan.py (0 Type3, 0 Shading, 0 Pattern) and pdfjs-test.mjs.
import { createRequire } from 'node:module';
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { join, basename } from 'node:path';

const [front, source, out] = process.argv.slice(2);
const require = createRequire(join(front, 'package.json'));
const { chromium } = require('playwright');
mkdirSync(join(out, 'emoji'), { recursive: true });

// Whole emoji, joined ones included (🧑‍💼, 👍🏽, 1️⃣, ▶️). Plain signs such as → ✓ © ▶ stay text.
const EMOJI = /\p{RGI_Emoji}/gv;
const name = (seq) => [...seq].map((c) => c.codePointAt(0).toString(16)).join('-');
// Only words between tags are touched: never the head, a tag, an attribute, a style, a script or a comment.
const SKIP = /(<style[\s\S]*?<\/style>|<script[\s\S]*?<\/script>|<!--[\s\S]*?-->|<[^>]*>)|([^<]+)/gi;
const inText = (part, fn) => part.replace(SKIP, (m, tag, text) => tag ?? text.replace(EMOJI, fn));

const source_html = readFileSync(source, 'utf8');
let at = source_html.search(/<body[\s>]/i);
if (at < 0) at = source_html.search(/<\/head>/i);
if (at < 0) at = 0;
const head = source_html.slice(0, at);
let body = source_html.slice(at);

const used = new Map();
inText(body, (seq) => (used.set(seq, (used.get(seq) ?? 0) + 1), seq));

const browser = await chromium.launch({ channel: 'chrome' });
const page = await browser.newPage({ deviceScaleFactor: 1 });
for (const seq of used.keys()) {
  // 100px emoji in the middle of a 128px square: shown at 1.28em, the emoji itself is 1em, as big as it was as text
  await page.setContent(
    `<meta charset="utf-8"><div style="width:128px;height:128px;display:grid;place-items:center;font:100px/1 'Segoe UI Emoji'">${seq}</div>`,
  );
  await page.locator('div').screenshot({ path: join(out, 'emoji', `${name(seq)}.png`), omitBackground: true });
}
await browser.close();

body = inText(body, (seq) => `<img class="emo" src="emoji/${name(seq)}.png" alt="">`);
const css = `.emo { width: 1.28em; height: 1.28em; vertical-align: -0.3em; }\n`;
let html = head + body;
html = html.includes('</style>') ? html.replace('</style>', `${css}</style>`) : html.replace(/<\/head>/i, `<style>${css}</style></head>`);
writeFileSync(join(out, basename(source)), html);
console.log(`${used.size} different emoji, ${[...used.values()].reduce((a, b) => a + b, 0)} swapped for pictures:`);
for (const [seq, n] of used) console.log(`  ${name(seq)}  x${n}`);
