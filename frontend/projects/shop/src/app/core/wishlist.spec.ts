import { TestBed } from '@angular/core/testing';
import { type CartLine, type CartPage, Messages, type WishlistPage, type WishRow } from 'ui';

import { Cart } from './cart';
import { Wishlist } from './wishlist';

const MUG = 7;
const PINK = { slug: 'chai-mug', name: 'Chai mug', colour: 'Pink' };

const row = (more: Partial<WishRow> = {}): WishRow => ({
  ...PINK,
  size: '',
  variant: MUG,
  price: '249.00',
  stand: 'OK',
  saved: '2026-12-01T10:00:00Z',
  ...more,
});

const line = (quantity: number): CartLine => ({
  variant: MUG,
  slug: 'chai-mug',
  name: 'Chai mug',
  colour: 'Pink',
  size: '',
  quantity,
  most: 9,
  each: '249.00',
  sum: '249.00',
  stand: 'OK',
});

const answer = (status: number, body: unknown): Response =>
  new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json' } });

/** Lets the answers that are on their way arrive. */
const settle = async (): Promise<void> => {
  for (let i = 0; i < 8; i++) await new Promise((r) => setTimeout(r));
};

interface Sent {
  method: string;
  path: string;
  body: Record<string, unknown> | null;
}

/**
 * A pretend shop with one mug, which keeps a cart and a wishlist and remembers what was sent. "hold" can keep an
 * answer back, and "refuse" can say no instead.
 */
function shop(options: { hold?: (sent: Sent) => Promise<void> | undefined; refuse?: (sent: Sent) => Response | undefined } = {}) {
  const sent: Sent[] = [];
  let mugs = 0;
  let saved: WishRow | null = null;
  let version = 0;
  const cart = (): CartPage => ({
    version,
    count: mugs,
    lines: mugs ? [line(mugs)] : [],
    total: { items: '0.00', delivery: '0.00', door: '0.00', freeFrom: '499.00', cashLimit: '5000.00', overCashLimit: false },
    place: { name: 'Bengaluru', pin: '560001' },
  });
  const wishlist = (): WishlistPage => ({ version, count: saved ? 1 : 0, rows: saved ? [saved] : [] });
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (path, init) => {
    const one: Sent = {
      method: init?.method ?? 'GET',
      path: String(path),
      body: init?.body ? JSON.parse(String(init.body)) : null,
    };
    sent.push(one);
    await options.hold?.(one);
    const no = options.refuse?.(one);
    if (no) return no;
    const [list, , move] = one.path.split('/').slice(3);
    if (one.method === 'GET') return answer(200, list === 'cart' ? cart() : wishlist());
    version++;
    if (move === 'to-cart') {
      saved = null;
      mugs += Number(one.body?.['quantity'] ?? 1);
    } else if (move === 'to-wishlist') {
      saved = row();
      mugs = Math.max(mugs - Number(one.body?.['quantity'] ?? 1), 0);
    } else if (list === 'cart') {
      mugs = Number(one.body?.['quantity']);
      return answer(200, cart());
    } else {
      saved = one.body?.['saved'] ? row({ size: String(one.body['size']) }) : null;
      return answer(200, wishlist());
    }
    return answer(200, { cart: cart(), wishlist: wishlist() });
  });
  return sent;
}

const start = async (): Promise<Wishlist> => {
  const wishlist = TestBed.inject(Wishlist);
  TestBed.tick();
  await settle();
  return wishlist;
};

const said = () => TestBed.inject(Messages).now();
const changes = (sent: Sent[]) => sent.filter((s) => s.method !== 'GET');

describe('the wishlist', () => {
  afterEach(() => vi.restoreAllMocks());

  it('asks the server what is saved when the shop opens', async () => {
    const sent = shop();
    const wishlist = await start();
    expect(sent.map((s) => s.path).sort()).toEqual(['/api/shop/cart', '/api/shop/wishlist']);
    expect(wishlist.count()).toBe(0);
    expect(wishlist.rows()).toEqual([]);
  });

  it('saves with the heart at once, and sends it in the background', async () => {
    const sent = shop();
    const wishlist = await start();
    wishlist.toggle({ ...PINK, size: '' });
    expect(wishlist.saved('chai-mug', 'Pink')).toBe(true);
    expect(wishlist.saved('chai-mug', 'Blue')).toBe(false);
    expect(wishlist.count()).toBe(1);
    expect(said()?.text).toBe('Saved to your wishlist.');
    expect(said()?.action?.label).toBe('View');
    await settle();
    expect(changes(sent)).toEqual([
      { method: 'PUT', path: '/api/shop/wishlist/chai-mug', body: expect.objectContaining({ colour: 'Pink', size: '', saved: true }) },
    ]);
    expect(wishlist.rows().map((r) => r.name)).toEqual(['Chai mug']);
    expect(wishlist.count()).toBe(1);
  });

  it('takes a thing out with a second press, and Undo puts it back in its place at once', async () => {
    const sent = shop();
    const wishlist = await start();
    wishlist.toggle(PINK);
    await settle();
    wishlist.toggle(PINK);
    expect(wishlist.saved('chai-mug', 'Pink')).toBe(false);
    expect(wishlist.rows()).toEqual([]);
    expect(wishlist.count()).toBe(0);
    expect(said()?.text).toBe('Removed from your wishlist.');
    await settle();
    said()?.action?.run();
    // the server has not answered yet, and the row is there already
    expect(wishlist.rows().map((r) => r.name)).toEqual(['Chai mug']);
    expect(wishlist.count()).toBe(1);
    await settle();
    expect(changes(sent).map((s) => s.body?.['saved'])).toEqual([true, false, true]);
    expect(changes(sent).at(-1)?.body?.['size']).toBe('');
  });

  it('moves a thing to the cart in one step, and Undo moves it back', async () => {
    const sent = shop();
    const wishlist = await start();
    const cart = TestBed.inject(Cart);
    wishlist.set(PINK, true);
    await settle();
    wishlist.move(wishlist.rows()[0], MUG, '');
    expect(wishlist.count()).toBe(0);
    expect(cart.quantity(MUG)).toBe(1);
    expect(cart.count()).toBe(1);
    expect(said()?.text).toBe('Moved to your cart.');
    await settle();
    expect(changes(sent).at(-1)).toEqual({
      method: 'POST',
      path: '/api/shop/wishlist/chai-mug/to-cart',
      body: expect.objectContaining({ colour: 'Pink', size: '', quantity: 1 }),
    });
    expect(cart.page()?.lines.map((l) => l.quantity)).toEqual([1]);
    expect(wishlist.page()?.rows).toEqual([]);

    said()?.action?.run();
    expect(cart.quantity(MUG)).toBe(0);
    expect(wishlist.rows().map((r) => r.name)).toEqual(['Chai mug']);
    await settle();
    expect(changes(sent).at(-1)).toMatchObject({ method: 'POST', path: `/api/shop/cart/${MUG}/to-wishlist` });
    expect(cart.page()?.lines).toEqual([]);
    expect(wishlist.page()?.rows.map((r) => r.name)).toEqual(['Chai mug']);
  });

  it('moves every thing whose kind is known in one step, and one Undo moves them all back', async () => {
    const sent = shop();
    const wishlist = await start();
    const cart = TestBed.inject(Cart);
    wishlist.set(PINK, true);
    await settle();
    // a thing in sizes whose size was not chosen stays
    const kurta = row({ slug: 'cotton-kurta', name: 'Cotton kurta', colour: 'Indigo', variant: undefined });
    wishlist.moveAll([wishlist.rows()[0], kurta]);
    expect(said()?.text).toBe('Moved 1 thing to your cart.');
    expect(cart.quantity(MUG)).toBe(1);
    expect(wishlist.count()).toBe(0);
    await settle();
    expect(changes(sent).at(-1)).toEqual({
      method: 'POST',
      path: '/api/shop/wishlist/chai-mug/to-cart',
      body: expect.objectContaining({ colour: 'Pink', size: '', quantity: 1 }),
    });
    expect(sent.some((s) => s.path.includes('cotton-kurta'))).toBe(false);

    said()?.action?.run();
    expect(cart.quantity(MUG)).toBe(0);
    expect(wishlist.rows().map((r) => r.name)).toEqual(['Chai mug']);
    await settle();
    expect(changes(sent).at(-1)).toEqual({
      method: 'POST',
      path: `/api/shop/cart/${MUG}/to-wishlist`,
      body: expect.objectContaining({ quantity: 1 }),
    });
    expect(cart.page()?.lines).toEqual([]);
    expect(wishlist.page()?.rows.map((r) => r.name)).toEqual(['Chai mug']);
  });

  it('saves a cart line for later in one step, and Undo puts back as many as can be had', async () => {
    const sent = shop();
    const wishlist = await start();
    const cart = TestBed.inject(Cart);
    cart.set(MUG, 3);
    await settle();
    // since they were put in, only 2 are left
    const undo = wishlist.later({ ...cart.lines()[0], stand: 'FEW', left: 2 });
    expect(cart.quantity(MUG)).toBe(0);
    expect(cart.count()).toBe(0);
    expect(wishlist.saved('chai-mug', 'Pink')).toBe(true);
    expect(wishlist.count()).toBe(1);
    await settle();
    expect(changes(sent).at(-1)).toEqual({
      method: 'POST',
      path: `/api/shop/cart/${MUG}/to-wishlist`,
      body: expect.objectContaining({ quantity: 3 }),
    });
    expect(cart.page()?.lines).toEqual([]);
    expect(wishlist.page()?.rows.map((r) => r.name)).toEqual(['Chai mug']);

    undo();
    expect(cart.quantity(MUG)).toBe(2);
    expect(wishlist.saved('chai-mug', 'Pink')).toBe(false);
    await settle();
    expect(changes(sent).at(-1)).toEqual({
      method: 'POST',
      path: '/api/shop/wishlist/chai-mug/to-cart',
      body: expect.objectContaining({ colour: 'Pink', size: '', quantity: 2 }),
    });
    expect(cart.page()?.lines.map((l) => l.quantity)).toEqual([2]);
    expect(wishlist.page()?.rows).toEqual([]);
  });

  it('keeps a thing that was saved before saved, when Undo brings back a line saved for later', async () => {
    const sent = shop();
    const wishlist = await start();
    const cart = TestBed.inject(Cart);
    wishlist.set(PINK, true);
    cart.set(MUG, 1);
    await settle();
    const undo = wishlist.later(cart.lines()[0]);
    await settle();
    undo();
    expect(cart.quantity(MUG)).toBe(1);
    expect(wishlist.saved('chai-mug', 'Pink')).toBe(true);
    await settle();
    expect(changes(sent).slice(-2).map((s) => `${s.method} ${s.path}`)).toEqual([
      'POST /api/shop/wishlist/chai-mug/to-cart',
      'PUT /api/shop/wishlist/chai-mug',
    ]);
    expect(changes(sent).at(-1)?.body).toMatchObject({ colour: 'Pink', saved: true });
    expect(cart.page()?.lines.map((l) => l.quantity)).toEqual([1]);
    expect(wishlist.page()?.rows.map((r) => r.name)).toEqual(['Chai mug']);
  });

  it('sends the changes in the order they were made, and a change after a move never takes its place', async () => {
    let arrive!: () => void;
    const first = new Promise<void>((r) => (arrive = r));
    let held = false;
    const sent = shop({
      hold: (s) => {
        if (s.method === 'GET' || held) return undefined;
        held = true;
        return first;
      },
    });
    const wishlist = await start();
    const cart = TestBed.inject(Cart);
    wishlist.set(PINK, true); // on its way
    wishlist.set(PINK, false);
    wishlist.set(PINK, true); // takes the place of the one before, which has not left yet
    wishlist.move(row(), MUG, '');
    cart.set(MUG, 2); // after the move: it goes after it
    expect(cart.quantity(MUG)).toBe(2);
    expect(wishlist.saved('chai-mug', 'Pink')).toBe(false);
    arrive();
    await settle();
    expect(changes(sent).map((s) => `${s.method} ${s.path}`)).toEqual([
      'PUT /api/shop/wishlist/chai-mug',
      'PUT /api/shop/wishlist/chai-mug',
      'POST /api/shop/wishlist/chai-mug/to-cart',
      `PUT /api/shop/cart/${MUG}`,
    ]);
    expect(changes(sent)[1].body?.['saved']).toBe(true);
    expect(cart.page()?.lines.map((l) => l.quantity)).toEqual([2]);
    expect(wishlist.page()?.rows).toEqual([]);
  });

  it('says in words when a move is refused, and asks for both lists again', async () => {
    const sent = shop({
      refuse: (s) => (s.path.endsWith('/to-cart') ? answer(422, { detail: 'This is not sold any more.' }) : undefined),
    });
    const wishlist = await start();
    const cart = TestBed.inject(Cart);
    wishlist.set(PINK, true);
    await settle();
    wishlist.move(wishlist.rows()[0], MUG, '');
    await settle();
    expect(said()?.text).toBe('This is not sold any more.');
    expect(sent.slice(-3).map((s) => `${s.method} ${s.path}`).sort()).toEqual([
      'GET /api/shop/cart',
      'GET /api/shop/wishlist',
      'POST /api/shop/wishlist/chai-mug/to-cart',
    ]);
    expect(cart.quantity(MUG)).toBe(0);
    expect(wishlist.rows().map((r) => r.name)).toEqual(['Chai mug']);
  });
});
