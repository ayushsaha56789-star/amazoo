import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import type { Me, PayoutOverview } from 'ui';

import { Staff } from '../core/staff';
import { PayoutsPage } from './payouts-page';

const someone = (roles: Me['roles']): Me => ({
  stage: 'IN',
  name: 'Test Person',
  email: 'person@example.com',
  roles,
  spares: 8,
  first: false,
  sample: false,
});

/** Nothing written yet: no rate is in the code. */
const OVERVIEW: PayoutOverview = {
  rates: { departments: [{ id: 3, name: 'Test department' }] },
  due: [
    {
      seller: 4,
      name: 'Test Brass',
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
        },
      ],
      sales: 798,
    },
  ],
  payouts: [],
};

describe('the payouts to sellers', () => {
  afterEach(() => vi.restoreAllMocks());

  async function shown(roles: Me['roles']): Promise<HTMLElement> {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async () => Response.json(OVERVIEW));
    TestBed.configureTestingModule({ providers: [provideRouter([])] });
    TestBed.inject(Staff).took(someone(roles));
    const view = TestBed.createComponent(PayoutsPage);
    await view.whenStable();
    return view.nativeElement as HTMLElement;
  }

  it('says no rate is written yet, and lets the owner write them', async () => {
    const el = await shown(['OWNER']);
    expect(el.querySelector('.facts')?.textContent).toContain('not written yet');
    expect(el.querySelector('form[aria-label="The tax rates"]')).not.toBeNull();
    expect(el.querySelector('ul[aria-label="Due today"]')?.textContent).toContain('Test Brass');
    expect(el.textContent).toContain('No payout made yet.');
  });

  it('shows who looks after the money what is due, but not the forms for the rates', async () => {
    const el = await shown(['MONEY']);
    expect(el.querySelector('ul[aria-label="Due today"]')?.textContent).toContain('Test Brass');
    expect(el.querySelector('form')).toBeNull();
  });
});
