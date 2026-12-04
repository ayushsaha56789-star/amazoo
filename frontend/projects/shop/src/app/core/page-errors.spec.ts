import { DOCUMENT, ErrorHandler } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';

import { Refused } from './api';
import { described, PageErrors, pattern, ShopErrors } from './page-errors';

const SHOP = 'https://amazoo.example';
const WORDS = "TypeError: Cannot read properties of undefined (reading 'price')";
const PLACES = '/chunk-7xO6-rjx.js:2:345\n/main-QSB2SOWM.js:1:23456';

/** A failure with the stack a browser, or the server, would give it. */
function failure(
  stack: string[],
  error: Error = new TypeError("Cannot read properties of undefined (reading 'price')"),
) {
  error.stack = stack.join('\n');
  return error;
}

/** A failure in the files of the shop, here. */
const ours = (words: string, origin: string, column = 1) =>
  failure([`Error: ${words}`, `    at ${origin}/main-QSB2SOWM.js:1:${column}`], new Error(words));

describe('a failure in a page', () => {
  afterEach(() => vi.restoreAllMocks());

  it('keeps only the places in the files of the shop, as Chrome, Firefox and Safari give them', () => {
    const chrome = failure([
      WORDS,
      `    at Sums.total (${SHOP}/chunk-7xO6-rjx.js:2:345)`,
      '    at Array.map (<anonymous>)',
      `    at ${SHOP}/main-QSB2SOWM.js?v=2:1:23456`,
      '    at chrome-extension://abcdefghijklmnop/content.js:9:9',
      '    at async load (https://elsewhere.example/main-QSB2SOWM.js:1:1)',
    ]);
    const firefox = failure([
      `total@${SHOP}/chunk-7xO6-rjx.js:2:345`,
      `@${SHOP}/main-QSB2SOWM.js:1:23456`,
      'moz-extension://abcdefgh/content.js:9:9',
      '',
    ]);
    const safari = failure([
      `total@${SHOP}/chunk-7xO6-rjx.js:2:345`,
      '[native code]',
      `global code@${SHOP}/main-QSB2SOWM.js:1:23456`,
    ]);
    for (const error of [chrome, firefox, safari]) {
      expect(described(error, SHOP)).toEqual({ what: WORDS, lines: PLACES });
    }
    // the words may end like a place, and are no place
    const said = failure(
      [`Error: no ${SHOP}/main-QSB2SOWM.js:9:9`, `    at ${SHOP}/main-QSB2SOWM.js:1:2`],
      new Error(`no ${SHOP}/main-QSB2SOWM.js:9:9`),
    );
    expect(described(said, SHOP)?.lines).toBe('/main-QSB2SOWM.js:1:2');
  });

  it('on the server, keeps the places in the files of the shop on its disk', () => {
    const angular = new Error('NG0203: inject() must be called from an injection context.');
    const made = failure(
      [
        'Error: NG0203: inject() must be called from an injection context.',
        '    at injectInjectorOnly (file:///srv/amazoo/shop/server/chunk-34NZG23U.mjs:3:120)',
        '    at file:///C:/Users/someone/amazoo/dist/shop/server/main.server.mjs:1:999',
        '    at process.processTicksAndRejections (node:internal/process/task_queues:105:5)',
        `    at ${SHOP}/main-QSB2SOWM.js:1:2`,
      ],
      angular,
    );
    expect(described(made, null)).toEqual({
      what: 'Error: NG0203: inject() must be called from an injection context.',
      lines: '/chunk-34NZG23U.mjs:3:120\n/main.server.mjs:1:999',
    });
    // and a browser does not take the disk of anyone for the shop
    expect(described(made, SHOP)?.lines).toBe('/main-QSB2SOWM.js:1:2');
  });

  it('sends at most 500 letters of its words, and 8 places', () => {
    const long = failure(
      ['x', ...Array.from({ length: 12 }, (_, i) => `    at ${SHOP}/chunk-7xO6-rjx.js:${i + 1}:1`)],
      new Error('x'.repeat(2000)),
    );
    const told = described(long, SHOP);
    expect(told?.what).toBe(`Error: ${'x'.repeat(493)}`);
    expect(told?.lines.split('\n')).toEqual(Array.from({ length: 8 }, (_, i) => `/chunk-7xO6-rjx.js:${i + 1}:1`));
    const unsaid = failure([`    at ${SHOP}/main-QSB2SOWM.js:1:2`], new RangeError(''));
    expect(described(unsaid, SHOP)?.what).toBe('RangeError');
  });

  it('says nothing of what is nobody to fix, or not the shop', () => {
    const here = [`    at ${SHOP}/main-QSB2SOWM.js:1:2`];
    const named = (name: string) => Object.assign(new Error('The operation was aborted.'), { name });
    for (const error of [
      new TypeError('Failed to fetch'),
      new TypeError('NetworkError when attempting to fetch resource.'),
      new TypeError('Load failed'),
      new TypeError('fetch failed'),
      new TypeError('The Internet connection appears to be offline.'),
      new TypeError(`Failed to fetch dynamically imported module: ${SHOP}/chunk-7xO6-rjx.js`),
      new TypeError('Importing a module script failed.'),
      new Error('ResizeObserver loop completed with undelivered notifications.'),
      new Refused(500, 'That did not work. Please try again.'),
      named('AbortError'),
      named('TimeoutError'),
      new Error('Resource is in an error state', {
        cause: new Error('One more', { cause: new TypeError('Failed to fetch') }),
      }),
      // what a file of others did, which the browser hides
      new Error('Script error.', { cause: new Event('error') }),
    ]) {
      expect(described(failure(here, error), SHOP)).toBeNull();
    }
    expect(described('Script error.', SHOP)).toBeNull();
    expect(described(null, SHOP)).toBeNull();
    expect(described({ name: 'TypeError', message: 'x', stack: here[0] }, SHOP)).toBeNull();
    expect(described(failure(['    at https://elsewhere.example/main-QSB2SOWM.js:1:2']), SHOP)).toBeNull();
    expect(described(failure([]), SHOP)).toBeNull();
  });

  it('names the page by its pattern, without what is in its address', async () => {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([
          { path: '', children: [] },
          { path: 'p/:slug', children: [] },
          { path: 'orders/:number', children: [] },
          { path: '**', children: [] },
        ]),
      ],
    });
    const router = TestBed.inject(Router);
    expect(pattern(router.routerState.snapshot.root)).toBeUndefined();
    const at = async (address: string) => {
      await router.navigateByUrl(address);
      return pattern(router.routerState.snapshot.root);
    };
    expect(await at('/p/chai-mug-2')).toBe('/p/:slug');
    expect(await at('/orders/AZ-2026-00042?from=email')).toBe('/orders/:number');
    expect(await at('/')).toBe('/');
    expect(await at('/no/such/page')).toBe('/**');
    expect(pattern(null)).toBeUndefined();
  });

  it('is told to the server once, and only the first five of a visit', async () => {
    const sent: { path: string; body: unknown }[] = [];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (path, init) => {
      sent.push({ path: String(path), body: JSON.parse(String(init?.body)) });
      return new Response(null, { status: 204 });
    });
    TestBed.configureTestingModule({ providers: [provideRouter([{ path: 'cart', children: [] }])] });
    await TestBed.inject(Router).navigateByUrl('/cart');
    const origin = TestBed.inject(DOCUMENT).location.origin;
    const errors = TestBed.inject(PageErrors);
    // telling never fails
    const broken = Object.defineProperty(new Error('x'), 'stack', {
      get: () => {
        throw new Error('no stack');
      },
    });
    expect(() => errors.report(broken)).not.toThrow();

    errors.report(ours('Not now', origin));
    errors.report(ours('Not now', origin)); // the same failure again
    errors.report(new TypeError('Failed to fetch'));
    expect(sent).toEqual([
      {
        path: '/api/shop/page-error',
        body: { what: 'Error: Not now', where: '/cart', lines: '/main-QSB2SOWM.js:1:1', made: false },
      },
    ]);

    // where a page that could not be opened would have been
    errors.report(ours('Not here', origin), null);
    expect(sent[1]?.body).toEqual({ what: 'Error: Not here', lines: '/main-QSB2SOWM.js:1:1', made: false });

    for (let column = 2; column < 9; column++) errors.report(ours('Not yet', origin, column));
    expect(sent.length).toBe(5);
  });

  it('is shown where Angular shows it, then told of', () => {
    const shown = vi.spyOn(console, 'error').mockImplementation(() => undefined);
    TestBed.configureTestingModule({ providers: [{ provide: ErrorHandler, useExisting: ShopErrors }] });
    const told = vi.spyOn(TestBed.inject(PageErrors), 'report').mockImplementation(() => undefined);
    const error = new Error('Not now');
    TestBed.inject(ErrorHandler).handleError(error);
    expect(shown).toHaveBeenCalledWith('ERROR', error);
    expect(told).toHaveBeenCalledWith(error);
  });
});
