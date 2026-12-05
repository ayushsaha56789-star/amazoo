import { TestBed } from '@angular/core/testing';
import type { CartPage, Shopper, WishlistPage } from 'ui';

import { Account } from './account';
import { Refused } from './api';
import { Lists } from './lists';

const SIGNED_IN: Shopper = {
  phone: '+91 98765 77001',
  email: 'asha@example.com',
  notice: '',
  emailNotice: '',
  testInbox: false,
};

const FILE = 'amazoo-your-data-2026-12-05.json';

const answer = (status: number, body: unknown, headers: Record<string, string> = {}): Response =>
  new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json', ...headers } });

/** Lets the answers that are on their way arrive. */
const settle = async (): Promise<void> => {
  for (let i = 0; i < 8; i++) await new Promise((r) => setTimeout(r));
};

interface Sent {
  method: string;
  path: string;
  body: Record<string, unknown> | null;
}

const cart = (): CartPage => ({
  version: 1,
  count: 0,
  lines: [],
  total: { items: '0.00', delivery: '0.00', door: '0.00', freeFrom: '499.00', cashLimit: '5000.00', overCashLimit: false },
  place: { name: 'Bengaluru', pin: '560001' },
});
const wishlist = (): WishlistPage => ({ version: 1, count: 0, rows: [] });

/**
 * A pretend shop with one shopper signed in, which remembers what was sent. "refuse" can say no instead, and
 * "unnamed" leaves the name of the file out.
 */
function shop(options: { refuse?: (sent: Sent) => Response | undefined; unnamed?: boolean } = {}) {
  const sent: Sent[] = [];
  let me: Shopper = SIGNED_IN;
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (path, init) => {
    const one: Sent = {
      method: init?.method ?? 'GET',
      path: String(path),
      body: init?.body ? JSON.parse(String(init.body)) : null,
    };
    sent.push(one);
    const no = options.refuse?.(one);
    if (no) return no;
    if (one.path === '/api/shop/me') return answer(200, me);
    if (one.path.startsWith('/api/shop/cart')) return answer(200, cart());
    if (one.path.startsWith('/api/shop/wishlist')) return answer(200, wishlist());
    if (one.path === '/api/shop/account/data') {
      const named: Record<string, string> = options.unnamed
        ? {}
        : { 'content-disposition': `attachment; filename="${FILE}"` };
      return answer(200, { shop: 'Amazoo', account: { phone: me.phone } }, named);
    }
    if (one.path === '/api/shop/account/delete' && one.method === 'POST') {
      me = { notice: '', emailNotice: '', testInbox: false };
      return answer(200, { kept: 2 });
    }
    return answer(404, { detail: 'There is no such page.' });
  });
  return sent;
}

const start = async (): Promise<Account> => {
  const account = TestBed.inject(Account);
  await settle();
  return account;
};

const refusal = (status: number, detail: string): Response => answer(status, { detail });

describe('the account', () => {
  afterEach(() => vi.restoreAllMocks());

  it('saves a copy of what the shop keeps under the name the shop gave it', async () => {
    const sent = shop();
    const account = await start();
    const { name, file } = await account.yourData();
    expect(name).toBe(FILE);
    expect(JSON.parse(await file.text())).toEqual({ shop: 'Amazoo', account: { phone: SIGNED_IN.phone } });
    expect(sent).toContainEqual({ method: 'GET', path: '/api/shop/account/data', body: null });
  });

  it('names the copy itself when the shop gives no name', async () => {
    shop({ unnamed: true });
    const account = await start();
    expect((await account.yourData()).name).toBe('your-data.json');
  });

  it('says in words why there is no copy', async () => {
    shop({
      refuse: (s) =>
        s.path === '/api/shop/account/data'
          ? refusal(422, 'Please sign in first: your account is kept with your mobile number.')
          : undefined,
    });
    const account = await start();
    const no = await account.yourData().catch((e: unknown) => e);
    expect(no).toBeInstanceOf(Refused);
    expect((no as Refused).status).toBe(422);
    expect((no as Refused).message).toBe('Please sign in first: your account is kept with your mobile number.');
  });

  it('deletes the account with the code: the browser is a guest after it, with other lists', async () => {
    const sent = shop();
    const account = await start();
    expect(account.signedIn()).toBe(true);
    const before = sent.length;

    expect(await account.delete('123456')).toEqual({ kept: 2 });
    expect(account.signedIn()).toBe(false);
    expect(account.me()?.phone).toBeUndefined();
    expect(account.me()?.email).toBeUndefined();

    await settle();
    const after = sent.slice(before);
    expect(after[0]).toEqual({ method: 'POST', path: '/api/shop/account/delete', body: { code: '123456' } });
    // the cart and the wishlist of the guest are asked for, and who is shopping
    expect(after.map((s) => s.path)).toEqual(
      expect.arrayContaining(['/api/shop/cart', '/api/shop/wishlist', '/api/shop/me']),
    );
    expect(account.signedIn()).toBe(false);
  });

  it('keeps the account when the code is wrong, and lets the changes of the lists go again', async () => {
    const sent = shop({
      refuse: (s) =>
        s.path === '/api/shop/account/delete' && s.method === 'POST'
          ? refusal(422, 'That code is not right. Please check it, or ask for a new one.')
          : undefined,
    });
    const account = await start();

    const no = await account.delete('000000').catch((e: unknown) => e);
    expect(no).toBeInstanceOf(Refused);
    expect((no as Refused).message).toBe('That code is not right. Please check it, or ask for a new one.');
    expect(account.signedIn()).toBe(true);
    expect(account.me()?.phone).toBe(SIGNED_IN.phone);

    // a change made now is not held back
    TestBed.inject(Lists).add({
      method: 'PUT',
      path: '/api/shop/cart/7',
      body: { key: 'a-key', quantity: 1 },
      answers: 'cart',
      cart: { variant: 7, quantity: 1 },
      sets: true,
    });
    await settle();
    expect(sent).toContainEqual({ method: 'PUT', path: '/api/shop/cart/7', body: { key: 'a-key', quantity: 1 } });
  });

  it('asks what deleting does, and texts the code that deletes', async () => {
    const sent = shop({
      refuse: (s) => {
        if (s.path === '/api/shop/account/delete' && s.method === 'GET') {
          return answer(200, { notYet: 'An order of yours is still on its way.', stays: ['Your orders stay.'] });
        }
        if (s.path === '/api/shop/account/delete/code') return answer(200, { phone: SIGNED_IN.phone, again: 30 });
        return undefined;
      },
    });
    const account = await start();
    expect(await account.deleting()).toEqual({
      notYet: 'An order of yours is still on its way.',
      stays: ['Your orders stay.'],
    });
    expect(await account.deleteCode()).toEqual({ phone: SIGNED_IN.phone, again: 30 });
    expect(sent).toContainEqual({ method: 'POST', path: '/api/shop/account/delete/code', body: {} });
  });
});
