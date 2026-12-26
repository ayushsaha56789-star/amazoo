import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import type { ProductForm } from 'ui';

import { PANEL, SELLER_PANEL } from '../core/panel';
import { ProductModel } from './product-model';

const MEDIA = '0b5e0c1e-4f4a-4c39-9d0e-3c5b7d1a2f60';
const variant = (id: number, colour: string) => ({ id, colour, size: 'One size' });
const BOTTLE = {
  id: 12,
  text: { name: 'Steel bottle, 750 ml' },
  variants: [variant(1, 'Blue'), variant(2, 'Black'), variant(3, 'Green'), variant(4, 'Blue')],
  model: { media: MEDIA, alt: 'Steel bottle with a loop on its cap', bytes: 1_430_000, variants: ['Blue', 'Black'] },
} as unknown as ProductForm;

describe('the 3D model of a product, on the admin website', () => {
  let sent: { method: string; url: string; body?: unknown }[];

  beforeEach(() => {
    sent = [];
    document.cookie = 'XSRF-TOKEN=key';
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const method = init?.method ?? 'GET';
      const body = init?.body ? JSON.parse(String(init.body)) : undefined;
      sent.push({ method, url: String(input), body });
      if (method === 'DELETE') return Response.json({ ...BOTTLE, model: undefined });
      return Response.json({ ...BOTTLE, model: { ...BOTTLE.model, alt: body?.alt } });
    });
  });

  afterEach(() => vi.restoreAllMocks());

  async function shown(product: ProductForm, { mayChange = true, seller = false } = {}) {
    TestBed.configureTestingModule({
      providers: [provideRouter([]), ...(seller ? [{ provide: PANEL, useValue: SELLER_PANEL }] : [])],
    });
    const page = TestBed.createComponent(ProductModel);
    page.componentRef.setInput('product', product);
    page.componentRef.setInput('mayChange', mayChange);
    const saved: ProductForm[] = [];
    page.componentInstance.saved.subscribe((p) => saved.push(p));
    await page.whenStable();
    const el: HTMLElement = page.nativeElement;
    const button = (text: string) =>
      [...el.querySelectorAll('button')].find((b) => b.textContent?.trim() === text) as HTMLButtonElement | undefined;
    return { page, el, button, saved };
  }

  it('shows what the model shows, how large it is, and which colours of the product it lacks', async () => {
    const { el } = await shown(BOTTLE);
    expect(el.textContent).toContain('Steel bottle with a loop on its cap');
    expect(el.textContent).toContain('1.4 MB');
    expect(el.textContent).toContain('Its colours: Blue and Black.');
    expect(el.textContent).toContain('Not in the model: Green. Shoppers who choose it see the model in its own colour');
    expect(el.querySelector('a[download]')?.getAttribute('href')).toBe(`/media/${MEDIA}/model.glb`);
    expect(el.querySelector('h3')?.textContent?.trim()).toBe('Put another 3D model in its place');
  });

  it('says when a product has no model yet, and offers to add one', async () => {
    const { el } = await shown({ ...BOTTLE, model: undefined });
    expect(el.textContent).toContain('No 3D model yet.');
    expect(el.querySelector('h3')?.textContent?.trim()).toBe('Add a 3D model');
    expect(el.querySelector('input[type=file]')?.getAttribute('accept')).toBe('.glb,model/gltf-binary');
  });

  it('changes what the model shows, at the seller’s own address', async () => {
    const { page, el, button, saved } = await shown(BOTTLE, { seller: true });
    button('Change')!.click();
    await page.whenStable();
    const alt = el.querySelector<HTMLInputElement>('form input[name=alt]')!;
    alt.value = 'Steel bottle, turning';
    button('Save')!.click();
    await page.whenStable();
    expect(sent).toContainEqual({
      method: 'PUT',
      url: '/api/seller/products/12/model',
      body: { alt: 'Steel bottle, turning' },
    });
    expect(saved.at(-1)?.model?.alt).toBe('Steel bottle, turning');
  });

  it('asks before it removes the model', async () => {
    const { page, el, button, saved } = await shown(BOTTLE);
    button('Remove')!.click();
    await page.whenStable();
    expect(el.textContent).toContain('Remove the 3D model?');
    expect(sent).toEqual([]);
    button('Yes, remove it')!.click();
    await page.whenStable();
    expect(sent).toContainEqual({ method: 'DELETE', url: '/api/admin/products/12/model', body: undefined });
    expect(saved.at(-1)?.model).toBeUndefined();
  });

  it('only shows the model to who may not change it', async () => {
    const { el, button } = await shown(BOTTLE, { mayChange: false });
    expect(el.textContent).toContain('Steel bottle with a loop on its cap');
    expect(button('Change')).toBeUndefined();
    expect(button('Remove')).toBeUndefined();
    expect(el.querySelector('form')).toBeNull();
  });
});
