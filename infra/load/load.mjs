// A load test of the shop: many shoppers at once, each going round the shop as people do: the front page, a
// department, a search, a product with its photo and its page, and the cart. At the end it says, for each kind of
// request, how many there were, how many went wrong, and how fast the shop answered: the median, p95, p99 and the
// slowest. It needs Node 22 or newer and nothing else. See docs/load-test.md.
//
//   node infra/load/load.mjs --site http://localhost:4600 --api http://localhost:4601 --shoppers 50 --minutes 3
//
// The shop holds back many new carts and searches from one network, so against the server only with --cart no, or
// from the server itself; the laptop's own copy of the shop has no such limits for the laptop.
import { randomUUID } from 'node:crypto';
import { parseArgs } from 'node:util';

const { values: o } = parseArgs({
  options: {
    site: { type: 'string' },
    api: { type: 'string' },
    shoppers: { type: 'string', default: '20' },
    minutes: { type: 'string', default: '2' },
    ramp: { type: 'string', default: '30' },
    think: { type: 'string', default: '1000' },
    cart: { type: 'string', default: 'yes' },
    user: { type: 'string' },
    p95: { type: 'string', default: '1000' },
    errors: { type: 'string', default: '1' },
    help: { type: 'boolean', short: 'h' },
  },
});

const HELP = `Usage: node infra/load/load.mjs --site URL [options]
  --site URL       the shop's pages, such as http://localhost:4600
  --api URL        the shop's server, when it is not at the same address (as with the laptop's own copy)
  --shoppers N     shoppers at the same time (20)
  --minutes M      how long (2)
  --ramp S         seconds until all shoppers are there (30)
  --think MS       how long a shopper looks before the next step, on average (1000); 0 for not at all
  --cart yes|no    whether shoppers put things in a cart (yes)
  --user NAME:PW   the name and password of the private test website
  --p95 MS         good when 95 of 100 answers come within this (1000)
  --errors PCT     good when at most this many of 100 answers are wrong (1)`;

if (o.help || !o.site) {
  console.log(HELP);
  process.exit(o.help ? 0 : 2);
}
const number = (name, min) => {
  const n = Number(o[name]);
  if (!Number.isFinite(n) || n < min) fail(`--${name} must be a number of at least ${min}.`);
  return n;
};
const site = o.site.replace(/\/$/, '');
const api = (o.api ?? o.site).replace(/\/$/, '');
const shoppers = number('shoppers', 1);
const minutes = number('minutes', 0.1);
const ramp = number('ramp', 0) * 1000;
const think = number('think', 0);
const maxP95 = number('p95', 1);
const maxErrors = number('errors', 0);
const withCart = o.cart !== 'no';
const auth = o.user ? { authorization: `Basic ${Buffer.from(o.user).toString('base64')}` } : {};
const TIMEOUT = 30_000;

function fail(text) {
  console.error(text);
  process.exit(2);
}

/** What was measured, for each kind of request. */
const kinds = new Map();
const recent = [];
let requests = 0;
let wrong = 0;
const firstErrors = new Map();

function note(kind, ms, ok, bytes, error) {
  let k = kinds.get(kind);
  if (!k) kinds.set(kind, (k = { times: [], errors: 0, bytes: 0 }));
  k.times.push(ms);
  k.bytes += bytes;
  requests++;
  recent.push(ms);
  if (!ok) {
    k.errors++;
    wrong++;
    if (!firstErrors.has(kind)) firstErrors.set(kind, error);
  }
}

/** One request of a shopper. The answer is read to its end, so its time counts what a browser waits. */
async function ask(shopper, kind, url, init = {}) {
  const started = performance.now();
  try {
    const answer = await fetch(url, {
      ...init,
      headers: { 'user-agent': 'amazoo-load-test', ...auth, ...shopper.cookies(), ...init.headers },
      redirect: 'manual',
      signal: AbortSignal.timeout(TIMEOUT),
    });
    const body = Buffer.from(await answer.arrayBuffer());
    shopper.keep(answer.headers.getSetCookie());
    const ok = answer.status >= 200 && answer.status < 300;
    note(kind, performance.now() - started, ok, body.length, ok ? '' : `${answer.status} ${url}`);
    return ok && (answer.headers.get('content-type') ?? '').includes('json')
      ? JSON.parse(body.toString())
      : null;
  } catch (e) {
    note(
      kind,
      performance.now() - started,
      false,
      0,
      `${e.name === 'TimeoutError' ? 'no answer in 30 s' : e.message} ${url}`,
    );
    return null;
  }
}

/** A shopper with cookies of their own, such as the one that knows their cart. */
function newShopper() {
  const jar = new Map();
  return {
    cookies: () => (jar.size ? { cookie: [...jar].map(([n, v]) => `${n}=${v}`).join('; ') } : {}),
    keep: (lines) => {
      for (const line of lines) {
        const [pair] = line.split(';');
        const at = pair.indexOf('=');
        if (at > 0) jar.set(pair.slice(0, at).trim(), pair.slice(at + 1).trim());
      }
    },
  };
}

const pick = (list) => list[Math.floor(Math.random() * list.length)];
const pause = (ms) => new Promise((done) => setTimeout(done, ms));
const look = () => (think ? pause(think * (0.5 + Math.random())) : Promise.resolve());

/** The shop as it is: its departments, the searches it suggests, and products that have a photo. */
async function learn() {
  const someone = newShopper();
  const shop = await ask(someone, 'learn', `${api}/api/shop`);
  if (!shop)
    fail(`The shop does not answer at ${api}/api/shop: ${[...firstErrors.values()].join('; ')}`);
  const wall = await ask(someone, 'learn', `${api}/api/shop/products`);
  const cards = wall?.cards ?? [];
  if (!cards.length) fail('The shop has no products to look at.');
  kinds.delete('learn');
  requests = 0;
  recent.length = 0;
  return {
    departments: (shop.departments ?? []).map((d) => d.slug),
    searches: shop.examples?.length ? shop.examples : cards.map((c) => c.name.split(' ')[0]),
    cards,
  };
}

/** One visit: what a shopper does, step by step, with a look between the steps. */
async function visit(shopper, shop, until) {
  const steps = [() => ask(shopper, 'page: front', `${site}/`)];
  if (shop.departments.length) {
    const department = encodeURIComponent(pick(shop.departments));
    steps.push(() =>
      ask(shopper, 'api: department', `${api}/api/shop/products?department=${department}`),
    );
  }
  const search = encodeURIComponent(pick(shop.searches));
  steps.push(() => ask(shopper, 'api: search', `${api}/api/shop/products?q=${search}`));
  const card = pick(shop.cards);
  steps.push(() =>
    ask(shopper, 'api: product', `${api}/api/shop/products/${encodeURIComponent(card.slug)}`),
  );
  if (card.picture?.widths?.length) {
    // the size a browser takes when it does not choose: as in the shop's own photos (ui/src/lib/photo.ts)
    const widths = card.picture.widths;
    const width = widths.find((w) => w >= 640) ?? Math.max(...widths);
    steps.push(() => ask(shopper, 'photo', `${api}/media/${card.picture.id}/${width}.webp`));
  }
  steps.push(() => ask(shopper, 'page: product', `${site}/p/${encodeURIComponent(card.slug)}`));
  if (withCart && card.variant != null && !card.soldOut) {
    steps.push(() =>
      ask(shopper, 'api: into the cart', `${api}/api/shop/cart/${card.variant}`, {
        method: 'PUT',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ quantity: 1, key: randomUUID() }),
      }),
    );
    steps.push(() => ask(shopper, 'api: cart', `${api}/api/shop/cart`));
  }
  for (const step of steps) {
    if (Date.now() >= until) return;
    await step();
    await look();
  }
}

async function shopperLoop(index, shop, until) {
  await pause((ramp * index) / shoppers);
  const shopper = newShopper();
  active++;
  while (Date.now() < until) await visit(shopper, shop, until);
  active--;
}

function percentile(sorted, p) {
  if (!sorted.length) return 0;
  return sorted[Math.min(sorted.length - 1, Math.ceil((p / 100) * sorted.length) - 1)];
}
const ms = (n) => `${Math.round(n)} ms`;
const kb = (bytes) => `${bytes < 10_240 ? (bytes / 1024).toFixed(1) : Math.round(bytes / 1024)} KB`;
const clock = (s) => `${Math.floor(s / 60)}:${String(Math.floor(s % 60)).padStart(2, '0')}`;

let active = 0;
const shop = await learn();
const started = Date.now();
const until = started + minutes * 60_000;
console.log(
  `${shoppers} shoppers for ${minutes} min (all there after ${ramp / 1000} s), a look of about ${think} ms between ` +
    `steps, ${withCart ? 'with' : 'without'} a cart. ${shop.cards.length} products, ${shop.departments.length} departments.`,
);
const progress = setInterval(() => {
  const times = recent.splice(0).sort((a, b) => a - b);
  console.log(
    `  ${clock((Date.now() - started) / 1000)}  shoppers ${active}  requests ${requests}  wrong ${wrong}` +
      `  p95 of the last 10 s ${ms(percentile(times, 95))}`,
  );
}, 10_000);
await Promise.all(Array.from({ length: shoppers }, (_, i) => shopperLoop(i, shop, until)));
clearInterval(progress);

const seconds = (Date.now() - started) / 1000;
const all = [];
const rows = [['', 'requests', 'wrong', 'median', 'p95', 'p99', 'slowest', 'size']];
for (const [kind, k] of [...kinds].sort(([a], [b]) => a.localeCompare(b))) {
  const t = k.times.sort((a, b) => a - b);
  all.push(...t);
  rows.push([
    kind,
    String(t.length),
    String(k.errors),
    ms(percentile(t, 50)),
    ms(percentile(t, 95)),
    ms(percentile(t, 99)),
    ms(t.at(-1) ?? 0),
    kb(k.bytes / Math.max(1, t.length)),
  ]);
}
all.sort((a, b) => a - b);
rows.push([
  'all',
  String(all.length),
  String(wrong),
  ms(percentile(all, 50)),
  ms(percentile(all, 95)),
  ms(percentile(all, 99)),
  ms(all.at(-1) ?? 0),
  '',
]);
const widths = rows[0].map((_, c) => Math.max(...rows.map((r) => r[c].length)));
console.log('');
for (const [i, r] of rows.entries()) {
  if (i === rows.length - 1) console.log(widths.map((w) => '-'.repeat(w)).join('  '));
  console.log(
    r.map((cell, c) => (c === 0 ? cell.padEnd(widths[c]) : cell.padStart(widths[c]))).join('  '),
  );
}
const errorShare = all.length ? (100 * wrong) / all.length : 100;
const p95 = percentile(all, 95);
console.log('');
console.log(
  `${Math.round(all.length / seconds)} requests a second, ${errorShare.toFixed(2)} % wrong.`,
);
for (const [kind, error] of firstErrors)
  console.log(`  the first wrong one of "${kind}": ${error}`);
const good = errorShare <= maxErrors && p95 <= maxP95;
console.log(
  good
    ? `Good: p95 ${ms(p95)} (at most ${maxP95} ms), wrong ${errorShare.toFixed(2)} % (at most ${maxErrors} %).`
    : `NOT GOOD: p95 ${ms(p95)} (at most ${maxP95} ms), wrong ${errorShare.toFixed(2)} % (at most ${maxErrors} %).`,
);
process.exit(good ? 0 : 1);
