import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import type { DepartmentRow, ProductForm } from 'ui';

import { PANEL, SELLER_PANEL } from '../core/panel';
import { ProductPage } from './product-page';

const KADHAI: ProductForm = {
  id: 12,
  slug: 'copper-kadhai',
  state: 'live',
  text: {
    version: 3,
    department: 1,
    name: 'Copper kadhai',
    summary: 'Hand-beaten.',
    facts: [],
    dispatchDays: 2,
    returnDays: 7,
    label: {
      countryOfOrigin: 'India',
      commonName: 'Cooking pot',
      netQuantity: '1 piece',
      makerRole: 'maker',
      makerName: 'Metal Works',
      makerAddress: '2 Lane, Moradabad 244001',
      importerName: '',
      careName: 'Care',
      careAddress: '2 Lane, Moradabad 244001',
      carePhone: '1800 123 4567',
      careEmail: 'care@test.invalid',
    },
    tax: { hsn: '', gstRate: 18 },
    tags: [],
  },
  variants: [],
  photos: [],
  videos: [],
  missing: [],
  canFilm: false,
  seller: 'Metal Traders',
  notOnSale: 'Amazoo has not set its commission yet, so nothing of other sellers is on sale.',
} as unknown as ProductForm;

const DEPARTMENTS: DepartmentRow[] = [{ id: 1, slug: 'kitchen', name: 'Kitchen', products: 1, live: 1 }];

describe('a product page, for the shop and for a seller', () => {
  let asked: string[];

  beforeEach(() => {
    asked = [];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input);
      asked.push(url);
      if (url.endsWith('/departments')) return Response.json(DEPARTMENTS);
      if (url.endsWith('/products/12')) return Response.json(KADHAI);
      return Response.json({}, { status: 404 });
    });
  });

  afterEach(() => vi.restoreAllMocks());

  async function shown(seller: boolean) {
    TestBed.configureTestingModule({
      providers: [provideRouter([]), ...(seller ? [{ provide: PANEL, useValue: SELLER_PANEL }] : [])],
    });
    const page = TestBed.createComponent(ProductPage);
    page.componentRef.setInput('id', '12');
    await page.whenStable();
    return page.nativeElement as HTMLElement;
  }

  it('shows the shop who sells it, why it is not on sale, and what goes well with it', async () => {
    const el = await shown(false);
    expect(asked).toContain('/api/admin/products/12');
    expect(el.textContent).toContain('Sold by Metal Traders');
    expect(el.textContent).toContain('shoppers cannot buy it now');
    expect(el.textContent).toContain('Amazoo has not set its commission yet');
    expect(el.querySelector('#goes-with')).not.toBeNull();
    expect(el.querySelector('a.back')?.getAttribute('href')).toBe('/products');
  });

  it('gives a seller their own addresses, and leaves out what is the shop’s work', async () => {
    const el = await shown(true);
    expect(asked).toEqual(expect.arrayContaining(['/api/seller/products/12', '/api/seller/departments']));
    expect(asked.some((url) => url.startsWith('/api/admin'))).toBe(false);
    expect(el.textContent).not.toContain('Sold by');
    expect(el.textContent).toContain('Amazoo has not set its commission yet');
    expect(el.querySelector('#goes-with')).toBeNull();
    expect([...el.querySelectorAll('nav .parts a')].map((a) => a.textContent?.trim())).not.toContain(
      'Goes well with this',
    );
    expect(el.querySelector('a.back')?.getAttribute('href')).toBe('/seller/products');
    expect(el.querySelector('a.back')?.textContent?.trim()).toBe('Your products');
    // a seller changes their own product, as who works on products and prices does
    expect([...el.querySelectorAll('button')].map((b) => b.textContent?.trim())).toContain('Take it off sale');
  });
});
