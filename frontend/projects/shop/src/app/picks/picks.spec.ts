import { Component, input, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import type { Card as CardView, PickRow, Picks as PickList, ShopInfo } from 'ui';
import { Words } from 'ui';

import { Cart } from '../core/cart';
import { Picking } from '../core/picks';
import { Pin } from '../core/pin';
import { Shop } from '../core/shop';
import { Card } from '../wall/card';
import { HI } from '../words/hi';
import { Picks } from './picks';

/** Only the name of a thing, in place of its whole card. */
@Component({ selector: 'shop-card', template: '{{ card().name }}' })
class Named {
  readonly card = input.required<CardView>();
  readonly sizes = input('');
}

const card = (name: string) => ({ slug: name.toLowerCase(), name }) as CardView;

const ROWS: PickRow[] = [
  { reason: 'CHOSEN', title: 'Goes well with this', cards: [card('Backpack'), card('Bottle')] },
  { reason: 'TOGETHER', title: 'Often bought with this', cards: [card('Watch')] },
  { reason: 'DEPARTMENT', title: 'More in Tech', cards: [card('Lamp')] },
];

describe('the rows of other things', () => {
  const info = signal<ShopInfo | null>(null);
  const lines = signal<unknown[]>([]);
  const picking = { product: vi.fn<(slug: string) => Promise<PickList>>(), cart: vi.fn<() => Promise<PickList>>() };

  beforeEach(() => {
    info.set({ name: 'Amazoo' } as ShopInfo);
    lines.set([]);
    picking.product.mockReset().mockResolvedValue({ rows: ROWS });
    picking.cart
      .mockReset()
      .mockResolvedValue({ rows: [{ ...ROWS[0], title: 'Goes well with what is in your cart' }] });
    TestBed.configureTestingModule({
      providers: [
        { provide: Picking, useValue: picking },
        { provide: Shop, useValue: { info } },
        { provide: Cart, useValue: { page: () => ({ lines: lines() }) } },
        { provide: Pin, useValue: { code: () => '' } },
      ],
    });
    TestBed.overrideComponent(Picks, { remove: { imports: [Card] }, add: { imports: [Named] } });
  });

  async function shown(slug: string | null): Promise<HTMLElement> {
    const page = TestBed.createComponent(Picks);
    page.componentRef.setInput('slug', slug);
    await page.whenStable();
    return page.nativeElement;
  }

  it('next to a product, says in one line that the team chose the first row, then come the others', async () => {
    const rows = await shown('wireless-headphones');
    expect(picking.product).toHaveBeenCalledWith('wireless-headphones');
    expect([...rows.querySelectorAll('h2')].map((h) => h.textContent?.trim())).toEqual([
      'Goes well with this',
      'Often bought with this',
      'More in Tech',
    ]);
    const why = rows.querySelectorAll('.why');
    expect(why.length).toBe(1);
    expect(why[0].textContent?.trim()).toBe('Chosen by the Amazoo team to go with this.');
    expect(why[0].closest('section')?.querySelector('h2')?.textContent).toContain('Goes well with this');
    expect(rows.querySelector('section')?.textContent).toContain('Backpack');
  });

  it('next to the cart, says that it goes with what is in it, and the team without a name while the shop is not known', async () => {
    info.set(null);
    lines.set([{}]);
    const rows = await shown(null);
    expect(picking.cart).toHaveBeenCalled();
    expect(rows.querySelector('.why')?.textContent?.trim()).toBe('Chosen by our team to go with what is in your cart.');
  });

  it('speaks Hindi once it is chosen, but for the names of the things', async () => {
    TestBed.inject(Words).use('hi', HI);
    const rows = await shown('wireless-headphones');
    expect([...rows.querySelectorAll('h2')].map((h) => h.textContent?.trim())).toEqual([
      'इसके साथ अच्छे लगेंगे',
      'अक्सर इसके साथ खरीदे गए',
      'Tech में और',
    ]);
    expect(rows.querySelector('.why')?.textContent?.trim()).toBe('Amazoo टीम ने इन्हें इसके साथ के लिए चुना है।');
    expect(rows.querySelector('section')?.textContent).toContain('Backpack');
  });

  it('shows nothing while nothing fits', async () => {
    picking.product.mockResolvedValue({ rows: [] });
    const rows = await shown('wooden-toy-train');
    expect(rows.querySelector('h2')).toBeNull();
    expect(rows.classList).toContain('none');
  });
});
