import {
  AngularNodeAppEngine,
  createNodeRequestHandler,
  isMainModule,
  writeResponseToNodeResponse,
} from '@angular/ssr/node';
import express from 'express';
import { join } from 'node:path';

const files = join(import.meta.dirname, '../browser');
/** The name of a built file changes with what is in it, so it can be kept for a year. */
const built = /-[A-Z0-9]{8}\.\w+$/;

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

app.use(
  express.static(files, {
    index: false,
    redirect: false,
    setHeaders: (res, path) =>
      res.setHeader('Cache-Control', built.test(path) ? 'public, max-age=31536000, immutable' : 'public, max-age=3600'),
  }),
);

// a page holds the delivery day of one person, so nothing in between may keep it
app.use((req, res, next) => {
  res.set('Cache-Control', 'private, no-cache');
  angular
    .handle(req)
    .then((page) => (page ? writeResponseToNodeResponse(page, res) : next()))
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
