// node pdfjs-test.mjs <frontend dir> <pdf.js lib dir> <pdf file> <out dir> [webview]
// Draws every page of a PDF with a given copy of pdf.js (here: the one inside the owner's VS Code PDF add-on) in Chrome,
// and says how much of each page has ink and whether drawing it failed.
// With "webview", the page gets the same Content-Security-Policy that the add-on gives its viewer inside VS Code.
import http from 'node:http';
import { createRequire } from 'node:module';
import { readFileSync, mkdirSync, existsSync } from 'node:fs';
import { join, basename } from 'node:path';

const [front, lib, pdf, out, mode] = process.argv.slice(2);
const require = createRequire(join(front, 'package.json'));
const { chromium } = require('playwright');
mkdirSync(out, { recursive: true });
const tag = `${basename(pdf, '.pdf')}${mode ? '-' + mode : ''}`;

const PAGE = `<!doctype html><meta charset="utf-8"><body style="margin:0;background:#777">
<script src="/build/pdf.js"></script>
<script>
(async () => {
  const out = [];
  try {
    pdfjsLib.GlobalWorkerOptions.workerSrc = '/build/pdf.worker.js';
    const doc = await pdfjsLib.getDocument({ url: '/doc.pdf', useWorkerFetch: false }).promise;
    for (let n = 1; n <= doc.numPages; n++) {
      const page = await doc.getPage(n);
      const viewport = page.getViewport({ scale: 1 });
      const canvas = document.createElement('canvas');
      canvas.width = Math.floor(viewport.width);
      canvas.height = Math.floor(viewport.height);
      canvas.style.cssText = 'display:block;margin:0 0 8px';
      document.body.append(canvas);
      const ctx = canvas.getContext('2d');
      let error = null;
      try {
        await page.render({ canvasContext: ctx, viewport }).promise;
      } catch (e) {
        error = String((e && e.message) || e);
      }
      const d = ctx.getImageData(0, 0, canvas.width, canvas.height).data;
      let ink = 0, painted = 0;
      for (let i = 0; i < d.length; i += 4) {
        if (d[i + 3] > 0) painted++;
        if (d[i + 3] > 0 && (d[i] < 235 || d[i + 1] < 235 || d[i + 2] < 235)) ink++;
      }
      const all = canvas.width * canvas.height;
      out.push({ page: n, ink: +((ink / all) * 100).toFixed(2), painted: +((painted / all) * 100).toFixed(1), error });
    }
  } catch (e) {
    out.push({ fatal: String((e && e.message) || e) });
  }
  window.__done = out;
})();
</script>`;

const files = (path) => {
  if (path === '/' || path === '/index.html') return [Buffer.from(PAGE), 'text/html; charset=utf-8'];
  if (path === '/doc.pdf') return [readFileSync(pdf), 'application/pdf'];
  const m = /^\/build\/([\w.-]+\.js)$/.exec(path);
  if (m && existsSync(join(lib, 'build', m[1]))) return [readFileSync(join(lib, 'build', m[1])), 'text/javascript'];
  return null;
};

const server = http.createServer((req, res) => {
  const hit = files(new URL(req.url, 'http://x').pathname);
  if (!hit) {
    res.writeHead(404);
    return res.end();
  }
  const head = { 'Content-Type': hit[1], 'Cache-Control': 'no-store' };
  if (mode === 'webview' && hit[1].startsWith('text/html')) {
    const src = `http://127.0.0.1:${server.address().port}`;
    // the add-on's own policy (out/src/pdfPreview.js), with its resource address in place of ${cspSource}
    head['Content-Security-Policy'] =
      `default-src 'none'; connect-src ${src}; script-src 'unsafe-inline' ${src}; style-src 'unsafe-inline' ${src}; img-src blob: data: ${src};`;
  }
  res.writeHead(200, head);
  res.end(hit[0]);
});
await new Promise((ok) => server.listen(0, '127.0.0.1', ok));

const browser = await chromium.launch({ channel: 'chrome' });
const page = await browser.newPage({ viewport: { width: 800, height: 1000 } });
const notes = new Map();
page.on('console', (m) => {
  const t = m.text().slice(0, 220);
  notes.set(t, (notes.get(t) ?? 0) + 1);
});
page.on('pageerror', (e) => notes.set('PAGE ERROR: ' + String(e.message).slice(0, 220), 1));
await page.goto(`http://127.0.0.1:${server.address().port}/`);
const result = await page.waitForFunction(() => window.__done, null, { timeout: 90_000 }).then((h) => h.jsonValue());
for (const r of result) console.log(JSON.stringify(r));
const canvases = page.locator('canvas');
for (let i = 0; i < (await canvases.count()); i++) await canvases.nth(i).screenshot({ path: join(out, `${tag}-p${i + 1}.png`) });
console.log('console:');
for (const [t, n] of notes) console.log(`  ${n}x ${t}`);
await browser.close();
server.close();
