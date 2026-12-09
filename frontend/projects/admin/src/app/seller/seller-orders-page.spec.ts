import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import type { SellerOrderList } from 'ui';

import { SellerOrdersPage } from './seller-orders-page';

const ORDERS: SellerOrderList = {
  rows: [
    {
      number: '123-456-789',
      status: 'PACKED',
      confirmedAt: '2026-12-02T10:15:00Z',
      arrivesOn: '2026-12-07',
      lines: [
        { sku: 'DIYA-1', name: 'Clay diya', colour: 'Red', size: '', quantity: 2, each: '₹1,099', sum: '₹2,198' },
      ],
      sum: '₹2,198',
    },
  ],
  total: 1,
  page: 1,
  pages: 1,
};

describe('a seller’s orders', () => {
  let asked: string[];

  afterEach(() => vi.restoreAllMocks());

  async function shown(answer: SellerOrderList, page?: string) {
    asked = [];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      asked.push(String(input));
      return Response.json(answer);
    });
    TestBed.configureTestingModule({ providers: [provideRouter([])] });
    const view = TestBed.createComponent(SellerOrdersPage);
    if (page) view.componentRef.setInput('page', page);
    await view.whenStable();
    return view.nativeElement as HTMLElement;
  }

  it('asks the seller’s own address, and shows each order with the seller’s things only', async () => {
    const el = await shown(ORDERS, '2');
    expect(asked).toEqual(['/api/seller/orders?page=2']);
    const order = el.querySelector('.orders li.panel');
    expect(order?.textContent).toContain('123-456-789');
    expect(order?.textContent).toContain('Packed');
    expect(order?.textContent).toContain('Promised to arrive by 7 Dec 2026');
    expect(order?.textContent).toContain('Clay diya');
    expect(order?.textContent).toContain('Red');
    expect(order?.textContent).toContain('2 × ₹1,099 = ₹2,198');
    expect(el.querySelector('[role=status]')?.textContent).toContain('1 order.');
  });

  it('says so when no order holds the seller’s things yet', async () => {
    const el = await shown({ rows: [], total: 0, page: 1, pages: 1 });
    expect(el.querySelector('[role=status]')?.textContent).toContain('No orders with your things yet.');
    expect(el.querySelector('.orders')).toBeNull();
    expect(el.querySelector('nav.pages')).toBeNull();
  });
});
