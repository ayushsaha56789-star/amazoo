// Starts the whole shop on this computer: database, server, shop website and admin website.
// Builds what has changed first. Ctrl+C stops everything again.
// --no-browser: no browser window. --no-meaning: the search reads only the words, as in the browser tests.
import { spawn, spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import {
  createReadStream,
  createWriteStream,
  existsSync,
  mkdirSync,
  openSync,
  readdirSync,
  readFileSync,
  renameSync,
  rmSync,
  statSync,
  writeFileSync,
} from 'node:fs';
import { createServer, request } from 'node:http';
import { dirname, extname, join, resolve, sep } from 'node:path';
import { Readable } from 'node:stream';
import { pipeline } from 'node:stream/promises';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const backend = join(root, 'backend');
const frontend = join(root, 'frontend');
const logs = join(root, '.local');
const meaning = join(logs, 'meaning');
const options = new Set(process.argv.slice(2));
const windows = process.platform === 'win32';

const SERVER = 8080;
const PAGES = 4300;
const SHOP = 4200;
const ADMIN = 4201;

const children = [];
const doors = [];
let stopping = false;

const say = (text) => console.log(text);

async function main() {
  mkdirSync(logs, { recursive: true });
  for (const port of [SHOP, ADMIN, SERVER, PAGES]) {
    if (await answers(port)) fail(`Port ${port} is in use. The shop may already be running: http://localhost:${SHOP}`);
  }
  build();
  const sense = !options.has('--no-meaning');
  if (sense) await fetchModel();

  say('Starting the database and the server...');
  const java = process.env.JAVA_HOME ? join(process.env.JAVA_HOME, 'bin', windows ? 'java.exe' : 'java') : 'java';
  const jar = join('target', 'shop-backend-local.jar');
  const server = run('server', java, [
    // the model that reads a search by its meaning needs about 110 MB of it
    '-Xmx384m',
    '-XX:+UseSerialGC',
    '-jar',
    jar,
    '--spring.profiles.active=local',
    '--shop.local.lifeline=true',
    ...(sense ? [] : ['--shop.meaning.folder=']),
  ]);
  const pages = run('website', process.execPath, [join(frontend, 'dist/shop/server/server.mjs')], {
    PORT: String(PAGES),
    SHOP_API: `http://127.0.0.1:${SERVER}`,
  });
  await ready('server', server, SERVER, '/actuator/health/readiness');
  await ready('website', pages, PAGES, '/icon.svg');

  const toServer = (req) => /^\/(api|media|actuator\/health)(\/|\?|$)/.test(req.url);
  const files = filesOf(join(frontend, 'dist/admin/browser'));
  open(SHOP, (req, res) => pass(req, res, toServer(req) ? SERVER : PAGES));
  open(ADMIN, (req, res) => (toServer(req) ? pass(req, res, SERVER) : files(req, res)));

  say('');
  say(`  Shop   http://localhost:${SHOP}`);
  say(`  Admin  http://localhost:${ADMIN}`);
  say('');
  say('Press Ctrl+C here to stop everything.');
  if (!options.has('--no-browser')) openBrowser(`http://localhost:${SHOP}`);
}

/**
 * Fetches the small model that reads a search by its meaning into .local/meaning, once: each file of
 * meaning-model.txt, checked against its size and SHA-256 sum. When that does not work, the shop starts all the same,
 * with a search that reads only the words, and the next start tries again.
 */
async function fetchModel() {
  const list = join(backend, 'src/main/resources/app/shop/search/meaning-model.txt');
  const files = readFileSync(list, 'utf8')
    .split('\n')
    .map((line) => line.trim())
    .filter((line) => line && !line.startsWith('#'))
    .map((line) => {
      const [name, sum, size, from] = line.split(/\s+/);
      return { name, sum, size: Number(size), from, file: join(meaning, name) };
    });
  const missing = files.filter((f) => !existsSync(f.file) || statSync(f.file).size !== f.size);
  if (!missing.length) return;
  const mb = Math.round(missing.reduce((all, f) => all + f.size, 0) / 1_000_000);
  say(`Fetching the model that reads a search by its meaning, ${mb} MB, only this once...`);
  mkdirSync(meaning, { recursive: true });
  for (const f of missing) {
    const part = `${f.file}.part`;
    try {
      const answer = await fetch(f.from, {
        headers: { 'user-agent': 'model-fetch/1.0' },
        signal: AbortSignal.timeout(3_600_000),
      });
      if (!answer.ok || !answer.body) throw new Error(`the answer was ${answer.status}`);
      const hash = createHash('sha256');
      let got = 0;
      let told = 0;
      await pipeline(
        Readable.fromWeb(answer.body),
        async function* (chunks) {
          for await (const chunk of chunks) {
            hash.update(chunk);
            got += chunk.length;
            const tenth = Math.floor((got * 10) / f.size);
            if (f.size > 100_000_000 && tenth > told && tenth < 10) say(`  ${(told = tenth) * 10}%`);
            yield chunk;
          }
        },
        createWriteStream(part),
      );
      if (got !== f.size || hash.digest('hex') !== f.sum) throw new Error(`${f.name} is not the file it should be`);
      renameSync(part, f.file);
    } catch (e) {
      rmSync(part, { force: true });
      say(`The model could not be fetched (${e.message}): the search reads only the words. The next start tries again.`);
      return;
    }
  }
  say('The model is here.');
}

/** Builds only what is older than its source. */
function build() {
  const jar = join(backend, 'target/shop-backend-local.jar');
  if (newest(join(backend, 'src'), join(backend, 'pom.xml')) > madeAt(jar)) {
    say('Building the server. The first time takes a few minutes...');
    const goals = ['-q', '-DskipTests', 'package'];
    if (windows) command(`"${join(backend, 'mvnw.cmd')}"`, goals, backend);
    else command('sh', ['./mvnw', ...goals], backend);
    markBuilt(jar);
  }
  if (madeAt(join(frontend, 'package-lock.json')) > madeAt(join(frontend, 'node_modules/.package-lock.json'))) {
    say('Getting the parts of the websites...');
    command('npm', ['ci', '--no-audit', '--no-fund'], frontend);
  }
  const sources = newest(join(frontend, 'projects'), join(frontend, 'angular.json'), join(frontend, 'package.json'));
  const oldest = Math.min(
    madeAt(join(frontend, 'dist/shop/server/server.mjs')),
    madeAt(join(frontend, 'dist/admin/browser/index.html')),
  );
  if (sources > oldest) {
    say('Building the websites...');
    command('npm', ['run', 'build'], frontend);
  }
}

// the build writes jars with a fixed date, so the time of the build is kept in a file next to it
function markBuilt(jar) {
  writeFileSync(`${jar}.built`, '');
}

function madeAt(file) {
  const mark = `${file}.built`;
  return Math.max(...[file, mark].map((f) => (existsSync(f) ? statSync(f).mtimeMs : 0)));
}

function newest(...paths) {
  return Math.max(
    ...paths.map((path) => {
      const at = statSync(path);
      if (!at.isDirectory()) return at.mtimeMs;
      return Math.max(0, ...readdirSync(path).map((name) => newest(join(path, name))));
    }),
  );
}

function command(name, args, cwd) {
  const options = { cwd, stdio: 'inherit', env: { ...process.env, NG_CLI_ANALYTICS: 'false' } };
  const { status, error } = windows
    ? spawnSync([name, ...args].join(' '), { ...options, shell: true })
    : spawnSync(name, args, options);
  if (error || status) fail('The build did not work. The reason is written above.');
}

function run(name, program, args, env = {}) {
  const log = openSync(join(logs, `${name}.log`), 'w');
  // the server stops by itself when this pipe closes, also when this window is closed
  const child = spawn(program, args, { cwd: backend, stdio: ['pipe', log, log], env: { ...process.env, ...env } });
  child.on('error', (e) => fail(`Could not start the ${name}: ${e.message}`));
  child.on('exit', (code) => {
    if (!stopping) fail(`The ${name} stopped (${code}).\n${lastLines(name)}`);
  });
  children.push(child);
  return child;
}

async function ready(name, child, port, path) {
  const until = Date.now() + 120_000;
  while (Date.now() < until && child.exitCode === null) {
    if ((await answers(port, path)) === 200) return;
    await new Promise((next) => setTimeout(next, 250));
  }
  fail(`The ${name} did not start in time.\n${lastLines(name)}`);
}

function lastLines(name) {
  const file = join(logs, `${name}.log`);
  return `${readFileSync(file, 'utf8').split('\n').slice(-25).join('\n')}\nThe whole text is in ${file}`;
}

function answers(port, path = '/') {
  return new Promise((done) => {
    const ask = request({ host: '127.0.0.1', port, path, timeout: 2000 }, (answer) => {
      answer.resume();
      done(answer.statusCode);
    });
    ask.on('timeout', () => ask.destroy());
    ask.on('error', () => done(0));
    ask.end();
  });
}

const THIS_COMPUTER = /^(localhost|127\.0\.0\.1|\[::1\])(:\d+)?$/;

/** Answers only to the names of this computer, so no website elsewhere can reach the shop with a trick of addresses. */
function open(port, handle) {
  const guarded = (req, res) => {
    if (!THIS_COMPUTER.test(req.headers.host ?? '')) {
      res.writeHead(421, { 'content-type': 'text/plain; charset=utf-8' });
      res.end('This shop only answers to http://localhost.');
      return;
    }
    try {
      handle(req, res);
    } catch {
      if (!res.headersSent) res.writeHead(400, { 'content-type': 'text/plain; charset=utf-8' });
      res.end('This address does not work.');
    }
  };
  const door = createServer(guarded);
  door.on('error', (e) => fail(`Port ${port} cannot be used: ${e.message}`));
  door.listen(port, '127.0.0.1');
  const also = createServer(guarded);
  also.on('error', () => undefined); // a computer without IPv6
  also.listen(port, '::1');
  doors.push(door, also);
}

function pass(req, res, port) {
  const onward = request(
    { host: '127.0.0.1', port, path: req.url, method: req.method, headers: req.headers },
    (answer) => {
      res.writeHead(answer.statusCode, answer.headers);
      answer.pipe(res);
    },
  );
  onward.on('error', () => {
    if (!res.headersSent) res.writeHead(502, { 'content-type': 'text/plain; charset=utf-8' });
    res.end('This part of the shop is not running. Please start it again.');
  });
  res.on('close', () => onward.destroy());
  req.pipe(onward);
}

const TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.json': 'application/json',
};

/**
 * What the admin may load and run: only its own files, as on the server (infra/server/Caddyfile). It has no script
 * written inside its page, so a script that somebody got into the words of a page does not run.
 */
const ADMIN_POLICY = [
  "default-src 'self'",
  "script-src 'self'",
  "style-src 'self' 'unsafe-inline'",
  "object-src 'none'",
  "base-uri 'self'",
  "form-action 'self'",
  "frame-ancestors 'none'",
].join('; ');

/** A website made of files. Addresses that are no file get the first page. */
function filesOf(folder) {
  return (req, res) => {
    let path = decodeURIComponent(new URL(req.url, 'http://localhost').pathname);
    let file = resolve(folder, `.${path}`);
    const inside = file.startsWith(folder + sep) && existsSync(file) && statSync(file).isFile();
    if (!inside) file = join(folder, 'index.html');
    res.writeHead(200, {
      'content-type': TYPES[extname(file)] ?? 'application/octet-stream',
      'cache-control': /-[A-Z0-9]{8}\.\w+$/.test(file) ? 'public, max-age=31536000, immutable' : 'no-cache',
      'x-content-type-options': 'nosniff',
      'x-frame-options': 'DENY',
      'content-security-policy': ADMIN_POLICY,
    });
    createReadStream(file).pipe(res);
  };
}

function openBrowser(address) {
  const [name, args] = windows
    ? ['cmd', ['/c', 'start', '', address]]
    : [process.platform === 'darwin' ? 'open' : 'xdg-open', [address]];
  spawn(name, args, { stdio: 'ignore', detached: true }).on('error', () => undefined);
}

function fail(text) {
  if (stopping) return;
  console.error(`\n${text}`);
  stop(1);
}

function stop(code = 0) {
  if (stopping) return;
  stopping = true;
  for (const door of doors) door.close();
  const [server, ...others] = children;
  for (const child of others) child.kill();
  const bye = () => process.exit(code);
  if (!server || server.exitCode !== null) return bye();
  server.once('exit', bye);
  server.stdin.end();
  setTimeout(() => {
    server.kill();
    bye();
  }, 15_000);
}

process.on('SIGINT', () => {
  say('\nStopping...');
  stop();
});
process.on('SIGTERM', () => stop());
process.on('SIGHUP', () => stop());

await main();
