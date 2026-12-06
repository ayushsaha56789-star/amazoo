import {
  AngularNodeAppEngine,
  createNodeRequestHandler,
  isMainModule,
  writeResponseToNodeResponse,
} from '@angular/ssr/node';
import express from 'express';
import { randomBytes } from 'node:crypto';
import { join } from 'node:path';

import { manifest } from './app-manifest';
import { policy, withNonce } from './page-nonce';

const files = join(import.meta.dirname, '../browser');
/** The name of a built file changes with what is in it, so it can be kept for a year. */
const built = /-[A-Z0-9]{8}\.\w+$/;
/** The shop's server, as the pages reach it (app.config.server.ts). */
const api = process.env['SHOP_API'] ?? 'http://127.0.0.1:8080';

const app = express();
const angular = new AngularNodeAppEngine();

app.disable('x-powered-by');

app.use((_, res, next) => {
  res.set({
    'X-Content-Type-Options': 'nosniff',
    'X-Frame-Options': 'DENY',
    'Referrer-Policy': 'strict-origin-when-cross-origin',
    'Permissions-Policy': 'camera=(), geolocation=(), payment=(), microphone=(self)',
  });
  next();
});

// what a phone or computer needs to keep the shop as an app, with the shop's own name (app-manifest.ts); without the
// server there is no name, and the browser asks again on the next page
app.get('/manifest.webmanifest', (_, res) => {
  fetch(`${api}/api/shop`, { headers: { accept: 'application/json' }, signal: AbortSignal.timeout(5000) })
    .then(async (answer) => {
      if (!answer.ok) throw new Error(`the server answered ${answer.status}`);
      const { name } = (await answer.json()) as { name?: unknown };
      if (typeof name !== 'string' || !name.trim()) throw new Error('the shop has no name');
      res
        .set('Cache-Control', 'public, max-age=3600')
        .type('application/manifest+json')
        .send(JSON.stringify(manifest(name.trim())));
    })
    .catch(() => res.status(503).set('Cache-Control', 'no-store').end());
});

app.use(
  express.static(files, {
    index: false,
    redirect: false,
    setHeaders: (res, path) =>
      res.setHeader('Cache-Control', built.test(path) ? 'public, max-age=31536000, immutable' : 'public, max-age=3600'),
  }),
);

// a page holds the delivery day of one person, so nothing in between may keep it; and its scripts run only with the
// nonce of this one answer (page-nonce.ts)
app.use((req, res, next) => {
  res.set('Cache-Control', 'private, no-cache');
  angular
    .handle(req)
    .then(async (page) => {
      if (!page) return next();
      const nonce = randomBytes(16).toString('base64');
      res.set('Content-Security-Policy', policy(nonce));
      if (!page.headers.get('content-type')?.startsWith('text/html')) return writeResponseToNodeResponse(page, res);
      const headers = new Headers(page.headers);
      headers.delete('content-length');
      const html = withNonce(await page.text(), nonce);
      const { status, statusText } = page;
      return writeResponseToNodeResponse(new Response(html, { status, statusText, headers }), res);
    })
    .catch(next);
});

if (isMainModule(import.meta.url)) {
  const port = Number(process.env['PORT'] ?? 4300);
  const host = process.env['HOST'] ?? '127.0.0.1';
  app.listen(port, host, (error) => {
    if (error) throw error;
    console.log(`The shop website is ready on ${host}:${port}`);
  });
}

export const reqHandler = createNodeRequestHandler(app);
