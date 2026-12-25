import type { Page } from '@playwright/test';

import { ADMIN, asSampleOwner } from './admin';
import { own } from './buying';
import { bigEnoughToPress, expect, fitsTheScreen, heading, open, test, usableByEverybody } from './test';

/** Usable with a screen reader and by touch, and nothing sticks out of a small screen. */
async function fine(page: Page): Promise<void> {
  // the menu stays at the top of a big screen, and a button half under it would be measured as too small
  await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }));
  await usableByEverybody(page);
  await bigEnoughToPress(page);
  await fitsTheScreen(page);
}

/** The bar at the bottom that says what just happened. */
const bar = (page: Page) => page.locator('ui-message-bar');
const saveButton = (page: Page) => page.getByRole('button', { name: 'Save the details' });

const DETAILS = `${ADMIN}/api/admin/shop-details`;

/** The admin API as the person signed in on this page: the key against forged requests comes from its cookie. */
async function ask(page: Page, method: 'GET' | 'PUT', url: string, data?: unknown): Promise<unknown> {
  const key = (await page.context().cookies(ADMIN)).find((c) => c.name === 'XSRF-TOKEN')?.value ?? '';
  const answer = await page.request.fetch(url, { method, headers: { 'x-xsrf-token': decodeURIComponent(key) }, data });
  expect(answer.ok(), await answer.text()).toBe(true);
  return answer.json();
}

test.describe('the details of the shop', () => {
  // a GSTIN that is not right is refused
  test.use({ expected: /\b422\b/ });

  test('show what invoices print, and a GSTIN that is not right is refused with what is wrong', async ({ page }) => {
    await asSampleOwner(page);
    await open(page, `${ADMIN}/shop`);
    await expect(heading(page)).toHaveText('Shop details');
    await expect(page).toHaveTitle('Shop details · Admin');
    await expect(page.getByText('Asking the server.')).toHaveCount(0);
    const gstin = page.getByLabel('GSTIN');
    // the tests sell without a GSTIN: with one, the invoices of all the other tests would change
    expect(await gstin.inputValue(), 'the shop of the tests has no GSTIN').toBe('');
    // a note counts the products on sale without a GST rate, and is not there when each has one, as the sample products
    // come with the rates suggested for them
    const { withoutRate } = (await ask(page, 'GET', DETAILS)) as { withoutRate: number };
    const note = page.locator('#without-rate');
    if (withoutRate) await expect(note).toContainText(`on sale ${withoutRate === 1 ? 'has' : 'have'} no GST rate yet`);
    else await expect(note).toHaveCount(0);
    await fine(page);

    // the last character of a GSTIN is worked out from the others, so a mistyped one is found at once
    await gstin.fill('29ABCDE1234F1Z5');
    await saveButton(page).click();
    const wrong = page.getByText('A letter or digit of this GSTIN is wrong', { exact: false });
    await expect(wrong).toContainText(/its last one does not fit the others\.\s+Please copy it again/);
    await expect(gstin).toBeFocused();
    await fine(page);

    await gstin.fill('29ABCDE1234F1Z');
    await saveButton(page).click();
    await expect(page.getByText('A GSTIN has 15 letters and digits, and this one has 14.', { exact: false })).toBeVisible();

    // nothing was saved
    await page.reload();
    await expect(page.getByLabel('GSTIN')).toHaveValue('');
  });

  test('are saved tidily, written in the log, and put back', async ({ page }, info) => {
    // the details are one for the whole shop, and both screens run at once: one of them changes them
    test.skip(info.project.use.isMobile === true, 'the laptop changes the details of the shop');
    await asSampleOwner(page);
    await open(page, `${ADMIN}/shop`);
    await expect(heading(page)).toHaveText('Shop details');
    const before = await ask(page, 'GET', DETAILS);
    const back = page.getByLabel('Return address');
    try {
      await back.fill('  Test Lane 7,   Kothrud \n\n  Pune 411038 ');
      await saveButton(page).click();
      await expect(bar(page)).toContainText('The details of the shop are saved.');
      await expect(back).toHaveValue('Test Lane 7, Kothrud\nPune 411038');
      await page.reload();
      await expect(page.getByLabel('Return address')).toHaveValue('Test Lane 7, Kothrud\nPune 411038');

      await open(page, `${ADMIN}/log`);
      await expect(page.getByText('Changed the details of the shop.').first()).toBeVisible();
    } finally {
      // what was there before, also when the test stopped on the way; a trouble here must not hide the first one
      await ask(page, 'PUT', DETAILS, before).catch((e: unknown) => console.error('The details were not put back:', e));
    }
  });
});

test('the tax of a product is one of the GST rates and an HSN code of 4, 6 or 8 digits', async ({ page }, info) => {
  // each screen a product of its own, as both run at once
  const name = own(info, 'Everyday shoes', 'Table plant with clay pot');
  await asSampleOwner(page);
  await open(page, `${ADMIN}/products`);
  const list = (await ask(page, 'GET', `${ADMIN}/api/admin/products?${new URLSearchParams({ q: name })}`)) as {
    rows: { id: number; name: string }[];
  };
  const id = list.rows.find((r) => r.name === name)?.id;
  expect(id, name).toBeTruthy();
  const url = `${ADMIN}/products/${id}`;
  await open(page, url);
  await expect(heading(page)).toHaveText(name);

  const rate = page.getByLabel('GST rate');
  const hsn = page.getByLabel('HSN code');
  const before = { rate: await rate.inputValue(), hsn: await hsn.inputValue() };
  // the rates of GST today, and none until the accountant says which
  expect(await rate.locator('option').allTextContents()).toEqual([
    'No rate yet',
    '0%',
    '0.25%',
    '1.5%',
    '3%',
    '5%',
    '18%',
    '40%',
  ]);
  try {
    await hsn.fill('69120');
    await saveButton(page).click();
    await expect(page.getByText('An HSN code has 4, 6 or 8 digits.')).toBeVisible();
    await expect(hsn).toBeFocused();

    await hsn.fill('6912 00');
    await rate.selectOption({ label: '5%' });
    await saveButton(page).click();
    await expect(bar(page)).toContainText('The details are saved.');
    await page.reload();
    await expect(page.getByLabel('HSN code')).toHaveValue('691200');
    await expect(page.getByLabel('GST rate')).toHaveValue('5');
    await fine(page);
  } finally {
    // as it was, also when the test stopped on the way; a trouble here must not hide the first one
    await (async () => {
      await open(page, url);
      await page.getByLabel('HSN code').fill(before.hsn);
      await page.getByLabel('GST rate').selectOption(before.rate);
      await saveButton(page).click();
      await expect(bar(page)).toContainText('The details are saved.');
    })().catch((e: unknown) => console.error(`The tax of ${name} was not put back:`, e));
  }
});
