import { TestBed } from '@angular/core/testing';
import { type CartLine, type CartPage, Messages } from 'ui';

import { Cart } from './cart';

const MUG = 7;

const line = (quantity: number, more: Partial<CartLine> = {}): CartLine => ({
  variant: MUG,
  slug: 'chai-mug',
  name: 'Chai mug',
  colour: 'White',
  size: '',
  quantity,
  most: 9,
  each: '249.00',
  sum: '249.00',
  stand: 'OK',
  ...more,
});

const page = (version: number, ...lines: CartLine[]): CartPage => ({
  version,
  count: lines.reduce((n, l) => n + l.quantity, 0),
  lines,
  total: {
    items: '0.00',
    delivery: '0.00',
    door: '0.00',
    freeFrom: '499.00',
    cashLimit: '5000.00',
    overCashLimit: false,
  },
  place: { name: 'Bengaluru', pin: '560001' },
});

const answer = (status: number, body: unknown): Response =>
  new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json' } });

/** Lets the answers that are on their way arrive. */
const settle = async (): Promise<void> => {
  for (let i = 0; i < 5; i++) await new Promise((r) => setTimeout(r));
};

interface Sent {
  method: string;
  path: string;
  body: { quantity: number; key: string } | null;
}

/** A pretend shop: answers every change with a cart that has that many mugs, and remembers what was sent. */
function shop(reply: (sent: Sent, version: number) => Response | Promise<Response> = (s, v) => answer(200, page(v, line(s.body!.quantity)))) {
  const sent: Sent[] = [];
  let version = 0;
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (path, init) => {
    const one: Sent = {
      method: init?.method ?? 'GET',
      path: String(path),
      body: init?.body ? JSON.parse(String(init.body)) : null,
    };
    sent.push(one);
    if (one.method === 'GET') return answer(200, page(version));
    return reply(one, ++version);
  });
  return sent;
}

const start = async (): Promise<Cart> => {
  const cart = TestBed.inject(Cart);
  TestBed.tick();
  await settle();
  return cart;
};

describe('the cart', () => {
  afterEach(() => vi.restoreAllMocks());

  it('asks the server what is in it when the shop opens', async () => {
    const sent = shop();
    const cart = await start();
    expect(sent.map((s) => s.path)).toEqual(['/api/shop/cart']);
    expect(cart.page()?.count).toBe(0);
  });

  it('shows a change at once and sends it in the background', async () => {
    const sent = shop();
    const cart = await start();
    cart.set(MUG, 2);
    expect(cart.quantity(MUG)).toBe(2);
    expect(cart.count()).toBe(2);
    expect(cart.saving()).toBe(true);
    await settle();
    expect(sent.at(-1)).toMatchObject({ method: 'PUT', path: `/api/shop/cart/${MUG}`, body: { quantity: 2 } });
    expect(sent.at(-1)?.body?.key).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
    expect(cart.saving()).toBe(false);
    expect(cart.lines().map((l) => l.quantity)).toEqual([2]);
  });

  it('sends one change at a time, and of quick presses only the last', async () => {
    let arrive!: () => void;
    const first = new Promise<void>((r) => (arrive = r));
    const sent = shop(async (s, v) => {
      if (v === 1) await first;
      return answer(200, page(v, line(s.body!.quantity)));
    });
    const cart = await start();
    cart.set(MUG, 1);
    cart.set(MUG, 2);
    cart.set(MUG, 3);
    await settle();
    expect(sent.filter((s) => s.method === 'PUT')).toHaveLength(1);
    expect(cart.quantity(MUG)).toBe(3);
    arrive();
    await settle();
    expect(sent.filter((s) => s.method === 'PUT').map((s) => s.body?.quantity)).toEqual([1, 3]);
    expect(cart.page()?.lines[0].quantity).toBe(3);
    expect(cart.saving()).toBe(false);
  });

  it('sends a change again with the same key when the shop could not be reached', async () => {
    let tries = 0;
    const sent = shop((s, v) => {
      if (++tries === 1) throw new TypeError('Failed to fetch');
      return answer(200, page(v, line(s.body!.quantity)));
    });
    const cart = await start();
    cart.set(MUG, 1);
    await settle();
    expect(TestBed.inject(Messages).now()?.text).toContain('We cannot reach the shop');
    expect(cart.quantity(MUG)).toBe(1);
    window.dispatchEvent(new Event('online'));
    await settle();
    const [one, two] = sent.filter((s) => s.method === 'PUT');
    expect(two.body?.key).toBe(one.body?.key);
    expect(cart.saving()).toBe(false);
  });

  it('says in words what the shop refused, and shows what it has', async () => {
    const sent = shop(() => answer(422, { detail: 'Only 2 left.' }));
    const cart = await start();
    cart.set(MUG, 3);
    await settle();
    expect(TestBed.inject(Messages).now()?.text).toBe('Only 2 left.');
    expect(cart.quantity(MUG)).toBe(0);
    expect(sent.map((s) => s.method)).toEqual(['GET', 'PUT', 'GET']);
  });

  it('can be taken out and put back with Undo', async () => {
    shop();
    const cart = await start();
    cart.set(MUG, 2);
    await settle();
    cart.remove(MUG, 'Chai mug');
    expect(cart.count()).toBe(0);
    const said = TestBed.inject(Messages).now();
    expect(said?.text).toBe('Chai mug was taken out.');
    said?.action?.run();
    expect(cart.quantity(MUG)).toBe(2);
  });
});
