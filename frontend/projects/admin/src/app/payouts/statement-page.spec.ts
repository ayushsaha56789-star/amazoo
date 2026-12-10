import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import type { PayoutStatement } from 'ui';

import { PANEL, SELLER_PANEL } from '../core/panel';
import { StatementPage } from './statement-page';

const STATEMENT: PayoutStatement = {
  payout: {
    id: 12,
    number: 'AZC/26-27/00001',
    seller: 4,
    sellerName: 'Test Brass',
    sales: 798,
    amount: 696.4,
    status: 'due',
    madeAt: '2026-12-10T10:15:00Z',
  },
  shopName: 'Test Shop',
  shopAddress: '1 Test Road, Bengaluru 560001',
  shopGstin: '',
  business: 'Test Brass Traders',
  sellerGstin: '29ABCFT1234A1Z5',
  sellerAddress: 'Shop 9, Test Cross, Bengaluru, Karnataka 560011',
  holder: 'Test Brass Traders',
  bankLast4: '6789',
  ifsc: 'ABCD0123456',
  lines: [
    {
      order: '123-456-789',
      name: 'Brass bell',
      colour: 'Gold',
      size: '',
      sku: 'BELL-1',
      quantity: 2,
      sold: 798,
      taxable: 676.27,
      percent: 10,
      commission: 79.8,
    },
  ],
  taxable: 676.27,
  commission: 79.8,
  gstRate: 18,
  commissionGst: 14.36,
  tcsRate: 1,
  tcs: 6.76,
  tdsRate: 0.1,
  tds: 0.68,
};

describe('the statement of a payout', () => {
  let asked: string[];

  afterEach(() => vi.restoreAllMocks());

  async function shown(seller: boolean) {
    asked = [];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      asked.push(String(input));
      return Response.json(STATEMENT);
    });
    TestBed.configureTestingModule({
      providers: [provideRouter([]), ...(seller ? [{ provide: PANEL, useValue: SELLER_PANEL }] : [])],
    });
    const view = TestBed.createComponent(StatementPage);
    view.componentRef.setInput('id', '12');
    await view.whenStable();
    return view.nativeElement as HTMLElement;
  }

  it('shows the things and the sums, and lets who looks after the money pay it', async () => {
    const el = await shown(false);
    expect(asked).toEqual(['/api/admin/payouts/12']);
    expect(el.querySelector('h1')?.textContent).toContain('AZC/26-27/00001');
    expect(el.querySelector('.lines tbody')?.textContent).toContain('Brass bell');
    const sums = el.querySelector('.sums')?.textContent ?? '';
    expect(sums).toContain('GST on the commission, 18%');
    expect(sums).toContain('TCS, GST section 52, 1%');
    expect(sums).toContain('₹696.40');
    expect(el.textContent).toContain('the account ending in 6789');
    expect(el.querySelector('#pay-title')).not.toBeNull();
  });

  it('shows a seller their own statement on their own address, with nothing to pay', async () => {
    const el = await shown(true);
    expect(asked).toEqual(['/api/seller/payouts/12']);
    expect(el.querySelector('.sums')?.textContent).toContain('₹696.40');
    expect(el.querySelector('#pay-title')).toBeNull();
    expect(el.querySelector('.back a')?.textContent).toContain('Your payouts');
  });
});
