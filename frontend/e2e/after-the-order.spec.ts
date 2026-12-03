import { addMug, newNumber, order, restock } from './buying';
import { ADMIN, asSampleOwner } from './admin';
import { expect, open, test } from './test';

/** Where the order is, as its shopper sees it: the steps that are done. */
const done = (page: import('@playwright/test').Page) =>
  page.getByRole('list', { name: 'Where your order is' }).getByRole('listitem').filter({ hasText: ', done' });

test('the shop packs and sends an order, and its shopper follows it', async ({ page, browser }) => {
  const mug = await addMug(page);
  const desk = await browser.newContext();
  try {
    await open(page, '/checkout');
    const number = await order(page, newNumber());
    await open(page, `/orders/${number}`);
    await expect(done(page)).toHaveCount(1);
    await expect(page.getByRole('button', { name: 'Cancel order' })).toBeVisible();

    const staff = await desk.newPage();
    await asSampleOwner(staff);
    await staff.goto(`${ADMIN}/orders`);
    await staff.getByRole('searchbox').fill(number);
    await staff.getByRole('button', { name: 'Find' }).click();
    await staff.getByRole('link', { name: number, exact: true }).click();
    await staff.getByRole('button', { name: 'Mark as packed' }).click();
    const awb = `SR${Date.now()}`.slice(0, 14);
    await staff.getByRole('textbox', { name: 'Parcel number (AWB)' }).fill(awb);
    await staff.getByRole('button', { name: 'Handed to the courier' }).click();
    await expect(staff.getByText('With the courier', { exact: true })).toBeVisible();

    await page.reload();
    await expect(done(page)).toHaveCount(3);
    await expect(page.getByText(`parcel number ${awb}`, { exact: false })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Cancel order' })).toHaveCount(0);
  } finally {
    await desk.close();
    await restock(browser, mug);
  }
});

test('a shopper cancels an order that is still in the shop', async ({ page, browser }) => {
  const mug = await addMug(page);
  try {
    await open(page, '/checkout');
    const number = await order(page, newNumber());
    await open(page, `/orders/${number}`);
    await page.getByRole('button', { name: 'Cancel order' }).click();
    await page.getByRole('button', { name: 'No, keep it' }).click();
    await page.getByRole('button', { name: 'Cancel order' }).click();
    await page.getByRole('button', { name: 'Yes, cancel it' }).click();
    await expect(page.getByRole('heading', { name: 'Cancelled' })).toBeVisible();
    await expect(page.getByText('There is nothing to pay.')).toBeVisible();
  } finally {
    await restock(browser, mug);
  }
});
