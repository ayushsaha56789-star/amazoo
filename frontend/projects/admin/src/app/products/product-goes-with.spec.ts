import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import type { GoesWithList, GoesWithRow, ProductForm, ProductList, ProductRow } from 'ui';

import { ProductGoesWith } from './product-goes-with';

const HEADPHONES = 10;
const row = (id: number, name: string, state = 'live'): GoesWithRow => ({ id, name, department: 'Carry', state });
const BACKPACK = row(7, 'Rainproof backpack, 24 L');
const BOTTLE = row(2, 'Steel bottle, 750 ml', 'stopped');
const found = (id: number, name: string) => ({ id, name, department: 'Kitchen', state: 'live' }) as ProductRow;

describe('what goes well with a product, on the admin website', () => {
  let kept: GoesWithList;
  let sent: { method: string; url: string; body?: unknown }[];

  beforeEach(() => {
    kept = { rows: [BACKPACK, BOTTLE], most: 8 };
    sent = [];
    document.cookie = 'XSRF-TOKEN=key';
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = String(input);
      const method = init?.method ?? 'GET';
      const body = init?.body ? JSON.parse(String(init.body)) : undefined;
      sent.push({ method, url, body });
      if (url.startsWith('/api/admin/products?')) {
        const list: ProductList = {
          rows: [found(HEADPHONES, 'Wireless headphones'), found(7, BACKPACK.name), found(3, 'Chai mug, 320 ml')],
          page: 1,
          pages: 1,
          total: 3,
          sellers: [],
        };
        return Response.json(list);
      }
      if (method === 'PUT') {
        const all = [BACKPACK, BOTTLE, row(3, 'Chai mug, 320 ml')];
        kept = { ...kept, rows: (body.ids as number[]).map((id) => all.find((r) => r.id === id)!) };
      }
      return Response.json(kept);
    });
    TestBed.configureTestingModule({ providers: [provideRouter([])] });
  });

  afterEach(() => vi.restoreAllMocks());

  async function shown(mayChange = true) {
    const page = TestBed.createComponent(ProductGoesWith);
    page.componentRef.setInput('product', { id: HEADPHONES } as ProductForm);
    page.componentRef.setInput('mayChange', mayChange);
    await page.whenStable();
    const el: HTMLElement = page.nativeElement;
    const button = (label: string) => el.querySelector<HTMLButtonElement>(`button[aria-label="${label}"]`);
    const names = () => [...el.querySelectorAll('ol .name')].map((n) => n.textContent?.trim());
    return { page, el, button, names };
  }

  it('shows the list in its order, says which is not on sale, and moves one later', async () => {
    const { page, el, button, names } = await shown();
    expect(sent[0]).toEqual({ method: 'GET', url: '/api/admin/products/10/goes-with', body: undefined });
    expect(names()).toEqual(['Rainproof backpack, 24 L', 'Steel bottle, 750 ml']);
    expect(el.textContent).toContain('Off sale: shoppers see it here once it is on sale.');
    expect(button('Move “Rainproof backpack, 24 L” earlier')?.disabled).toBe(true);

    button('Move “Rainproof backpack, 24 L” later')!.click();
    await page.whenStable();
    expect(sent.at(-1)).toEqual({ method: 'PUT', url: '/api/admin/products/10/goes-with', body: { ids: [2, 7] } });
    expect(names()).toEqual(['Steel bottle, 750 ml', 'Rainproof backpack, 24 L']);

    button('Take away “Steel bottle, 750 ml”')!.click();
    await page.whenStable();
    expect(sent.at(-1)?.body).toEqual({ ids: [7] });
    expect(names()).toEqual(['Rainproof backpack, 24 L']);
  });

  it('finds products by name, leaves out this one and those in the list, and adds one at the end', async () => {
    const { page, el, button, names } = await shown();
    const q = el.querySelector<HTMLInputElement>('#gw-q')!;
    q.value = 'a';
    q.form!.requestSubmit();
    await page.whenStable();
    expect(sent.at(-1)?.url).toBe('/api/admin/products?q=a&page=1');
    expect([...el.querySelectorAll('ul .name')].map((n) => n.textContent?.trim())).toEqual(['Chai mug, 320 ml']);
    expect(el.textContent).toContain('1 product to add.');

    button('Add “Chai mug, 320 ml”')!.click();
    await page.whenStable();
    expect(sent.at(-1)?.body).toEqual({ ids: [7, 2, 3] });
    expect(names()).toEqual(['Rainproof backpack, 24 L', 'Steel bottle, 750 ml', 'Chai mug, 320 ml']);
    expect(el.textContent).toContain('Every product found with “a” in its name is this one or in the list already.');
  });

  it('adds no more once the list is full', async () => {
    kept = { rows: [BACKPACK, BOTTLE], most: 2 };
    const { page, el, button } = await shown();
    expect(el.textContent).toContain('The list is full. Take a product away to add another.');
    const q = el.querySelector<HTMLInputElement>('#gw-q')!;
    q.form!.requestSubmit();
    await page.whenStable();
    expect(button('Add “Chai mug, 320 ml”')?.disabled).toBe(true);
  });

  it('lets who may not change products only look', async () => {
    const { el, names } = await shown(false);
    expect(names()).toEqual(['Rainproof backpack, 24 L', 'Steel bottle, 750 ml']);
    expect(el.querySelector('button')).toBeNull();
    expect(el.querySelector('#gw-q')).toBeNull();
  });
});
