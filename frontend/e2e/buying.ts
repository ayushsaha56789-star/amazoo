import { randomUUID } from 'node:crypto';

import type { Browser, Page, TestInfo } from '@playwright/test';

import { ADMIN, asSampleOwner } from './admin';
import { expect, heading, open } from './test';

/** What the tests of the checkout and of the orders share: a cart, the checkout, the code, and the stock put back. */

export const MUG = 'Chai mug, 320 ml';
export const UMBRELLA = 'wide-umbrella-one-hand-open';
/** How many of every colour the sample shop has. The tests that sell some put the stock back. */
export const SAMPLE_LEFT = 25;

export const cartTab = (page: Page) => page.getByRole('link', { name: /^Cart(,|$)/ });
export const yours = (page: Page) => page.getByRole('complementary', { name: 'Your order' });
export const placeOrder = (page: Page) => yours(page).getByRole('button', { name: 'Place order' });
export const box = (page: Page, name: string) => page.getByRole('textbox', { name, exact: true });
export const stateBox = (page: Page) => page.getByRole('combobox', { name: 'State' });
export const confirming = (page: Page) => page.getByRole('heading', { name: 'Confirm your order' });
/** Until the shop really sends texts, the checkout and the sign-in page show them here. */
export const inbox = (page: Page) => page.getByRole('complementary', { name: 'Test inbox' });
export const useCode = (page: Page) => inbox(page).getByRole('button', { name: 'Use this code' });

/** A number of its own for every shopper, so that the waits between the codes of one number do not meet. */
export const newNumber = () => `9${String(Math.floor(Math.random() * 1e9)).padStart(9, '0')}`;
/** A number as the shop shows it. */
export const shown = (number: string) => `+91 ${number.slice(0, 5)} ${number.slice(5)}`;
/** The phone and the laptop run at the same time; each takes a colour of its own when a test counts the stock. */
export const own = (info: TestInfo, phone: string, laptop: string) =>
  info.project.name.startsWith('phone') ? phone : laptop;

/** A guest puts the mug in the cart with the + on the home page. Says which size or colour it was. */
export async function addMug(page: Page): Promise<number> {
  await open(page, '/');
  const saved = page.waitForResponse(
    (r) => r.url().includes('/api/shop/cart/') && r.request().method() === 'PUT' && r.ok(),
  );
  await page.getByRole('button', { name: `Add ${MUG} to the cart` }).click();
  return Number(new URL((await saved).url()).pathname.split('/').pop());
}

/** Puts a size or colour in the cart the way the shop does, for one that has no + of its own on the home page. */
export async function putInCart(page: Page, variant: number, quantity: number): Promise<void> {
  const answer = await page.request.put(`/api/shop/cart/${variant}`, { data: { quantity, key: randomUUID() } });
  expect(answer.ok(), await answer.text()).toBe(true);
}

/** Where the parcel goes, and the number for the code. */
export async function fillIn(page: Page, number: string): Promise<void> {
  await box(page, 'PIN code').fill('560001');
  // the town and the state come with the PIN code
  await expect(box(page, 'Town or city')).toHaveValue('Bengaluru');
  await expect(stateBox(page)).toHaveValue('Karnataka');
  await box(page, 'Full name').fill('Asha Rao');
  await box(page, 'House or flat, and building').fill('Flat 12, Lake View Apartments');
  await box(page, 'Mobile number').fill(number);
}

/** At the checkout: where it goes, "Place order", and the code from the text. Says the number of the order. */
export async function order(page: Page, number: string): Promise<string> {
  await fillIn(page, number);
  await placeOrder(page).click();
  await expect(confirming(page)).toBeVisible();
  await useCode(page).click();
  await expect(heading(page)).toHaveText('Thank you');
  const said = page.getByText(/^Order number \d{3}-\d{3}-\d{3,}$/);
  await expect(said).toBeVisible();
  return /\d{3}-\d{3}-\d{3,}/.exec((await said.textContent()) ?? '')![0];
}

export interface StockRow {
  variant: number;
  colour: string;
  left: number;
}

/** The stock page of the admin website, as the sample owner, in a browser of its own. */
export async function stockDesk(browser: Browser) {
  const context = await browser.newContext();
  const page = await context.newPage();
  await asSampleOwner(page);
  const rows = async (q: string): Promise<StockRow[]> => {
    const answer = await page.request.get(`${ADMIN}/api/admin/stock?${new URLSearchParams({ q })}`);
    expect(answer.ok(), await answer.text()).toBe(true);
    return (await answer.json()).rows;
  };
  return {
    rows,
    async find(q: string, colour: string): Promise<StockRow> {
      const row = (await rows(q)).find((r) => r.colour === colour);
      expect(row, `${q} in ${colour}`).toBeTruthy();
      return row!;
    },
    async left(variant: number, q: string): Promise<number | undefined> {
      return (await rows(q)).find((r) => r.variant === variant)?.left;
    },
    async set(variant: number, left: number): Promise<void> {
      await rows('');
      const key = (await context.cookies(ADMIN)).find((c) => c.name === 'XSRF-TOKEN')?.value ?? '';
      const answer = await page.request.put(`${ADMIN}/api/admin/stock/${variant}`, {
        headers: { 'x-xsrf-token': decodeURIComponent(key) },
        data: { left },
      });
      expect(answer.ok(), await answer.text()).toBe(true);
    },
    close: () => context.close(),
  };
}

/** Puts back what a test sold, so that the next run finds the sample shop as it was. */
export async function restock(browser: Browser, variant: number): Promise<void> {
  const desk = await stockDesk(browser);
  try {
    await desk.set(variant, SAMPLE_LEFT);
  } finally {
    await desk.close();
  }
}
