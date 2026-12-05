import type { Browser, Page } from '@playwright/test';

import { ADMIN, asSampleOwner } from './admin';
import { addMug, newNumber, order, restock } from './buying';
import { bigEnoughToPress, expect, fitsTheScreen, open, test, usableByEverybody } from './test';

/** Usable with a screen reader and by touch, and nothing sticks out of a small screen. */
async function fine(page: Page): Promise<void> {
  // the menu stays at the top of a big screen, and a button half under it would be measured as too small
  await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }));
  await usableByEverybody(page);
  await bigEnoughToPress(page);
  await fitsTheScreen(page);
}

/** A shopper in a browser of their own, as big as a laptop's. */
async function shopper(browser: Browser): Promise<{ page: Page; close: () => Promise<void> }> {
  const context = await browser.newContext({
    baseURL: 'http://localhost:4200',
    locale: 'en-IN',
    timezoneId: 'Asia/Kolkata',
  });
  return { page: await context.newPage(), close: () => context.close() };
}

/** The shop packs the order and hands it to the courier. */
async function send(staff: Page, number: string): Promise<void> {
  await staff.goto(`${ADMIN}/orders/${number}`);
  await staff.getByRole('button', { name: 'Mark as packed' }).click();
  await staff.getByRole('textbox', { name: 'Parcel number (AWB)' }).fill(`SR${Date.now()}${Math.floor(Math.random() * 90 + 10)}`);
  await staff.getByRole('button', { name: 'Handed to the courier' }).click();
  await expect(staff.getByRole('button', { name: 'Out for delivery' })).toBeVisible();
}

const notDelivered = (page: Page) => page.getByRole('button', { name: 'Not delivered: it comes back' });
const because = (page: Page, name: string) => page.getByRole('radio', { name, exact: true });
const said = (page: Page) => page.getByRole('textbox', { name: /^What the courier said/ });
const state = (page: Page) => page.locator('p.state');

/** Where the order is, as its shopper sees it: the steps that are done. */
const done = (page: Page) =>
  page.getByRole('list', { name: 'Where your order is' }).getByRole('listitem').filter({ hasText: ', done' });

test.describe('parcels that come back', () => {
  // the mistakes are said by the server, and the browser notes each of those answers
  test.use({ expected: /\b422\b/ });

  test('a parcel refused at the door comes back: its shopper pays nothing, and the staff check what is fine', async ({
    page,
    browser,
  }) => {
    // from the cart to the shelf, with both sides checked for everybody: longer than most tests
    test.slow();
    const shop = await shopper(browser);
    let mug = 0;
    try {
      mug = await addMug(shop.page);
      await open(shop.page, '/checkout');
      const number = await order(shop.page, newNumber());

      await asSampleOwner(page);
      await send(page, number);
      await page.getByRole('button', { name: 'Out for delivery' }).click();
      await expect(page.getByRole('button', { name: 'Delivered, cash collected' })).toBeVisible();

      // the courier could not hand it over: nothing chosen, then another reason without the words
      await notDelivered(page).click();
      await expect(page.getByText('Please choose why it was not delivered.')).toBeVisible();
      await expect(because(page, 'Refused at the door')).toBeFocused();
      await fine(page);
      await because(page, 'Another reason').check();
      await notDelivered(page).click();
      await expect(page.getByText('Please write why it was not delivered.')).toBeVisible();
      await expect(said(page)).toBeFocused();

      await because(page, 'Refused at the door').check();
      await said(page).fill('  The shopper said   they did not order it. ');
      await notDelivered(page).click();
      await expect(state(page)).toHaveText(/^Coming back · not delivered, so there is no cash to collect$/);
      const back = page.getByRole('region', { name: 'Not delivered' });
      await expect(back).toContainText('Refused at the door, as the courier says');
      await expect(back).toContainText('Written down: The shopper said they did not order it.');
      await expect(back).toContainText('On its way back to the shop. Nothing is to be paid.');
      await expect(page.getByText('It stays, marked cancelled: the parcel was not delivered.')).toBeVisible();
      await expect(page.getByRole('link', { name: 'Download the label (PDF)' })).toHaveCount(0);
      await expect(notDelivered(page)).toHaveCount(0);
      await fine(page);

      // its shopper sees why, and that there is nothing to pay
      await open(shop.page, `/orders/${number}`);
      await expect(shop.page.getByRole('heading', { name: 'Not delivered' })).toBeVisible();
      await expect(shop.page.getByText('The courier says the parcel was refused at the door.')).toBeVisible();
      await expect(shop.page.getByText('It comes back to us, and there is nothing to pay.')).toBeVisible();
      await expect(shop.page.getByRole('complementary', { name: 'Payment' })).toContainText(/To pay\s*Nothing/);
      await expect(done(shop.page)).toHaveCount(5);
      await expect(done(shop.page).last()).toContainText('Not delivered');
      await expect(shop.page.getByRole('button', { name: 'Cancel order' })).toHaveCount(0);
      await expect(shop.page.getByText('The courier says')).toHaveCount(1);
      await fine(shop.page);
      await open(shop.page, '/orders');
      await expect(
        shop.page.getByRole('listitem').filter({ has: shop.page.getByRole('link', { name: `Order ${number}` }) }),
      ).toContainText('Not delivered: nothing to pay');

      // back in the shop, the staff open it: the mug is broken, so nothing goes back on the shelf
      const mugFine = page.getByRole('combobox', { name: /how many are fine\?$/ });
      await expect(mugFine).toHaveValue('1');
      await mugFine.selectOption('0');
      await page.getByRole('button', { name: 'Checked: back in the shop' }).click();
      await expect(page.getByText('Please write what was missing or not fine.')).toBeVisible();
      const damage = page.getByRole('textbox', { name: /^What was missing or not fine\?/ });
      await expect(damage).toBeFocused();
      await fine(page);
      await damage.fill('The mug came back broken.');
      await page.getByRole('button', { name: 'Checked: back in the shop' }).click();
      await expect(state(page)).toHaveText(/^Back in the shop · not delivered, so there is no cash to collect$/);
      await expect(back).toContainText(/Checked .+: 0 of 1 thing back on the shelf\./);
      await expect(back).toContainText('Not fine: The mug came back broken.');
      await expect(page.getByText('Nothing more to do.')).toBeVisible();
      await expect(page.getByRole('list').filter({ hasText: 'Back in the shop ·' })).toContainText('Coming back ·');
      await fine(page);

      // the list of orders has it under its step
      await page.getByRole('link', { name: 'All orders' }).click();
      await page.getByRole('link', { name: /^Back in the shop \d+$/ }).click();
      await page.getByRole('searchbox').fill(number);
      await page.getByRole('button', { name: 'Find', exact: true }).click();
      const row = page.getByRole('list', { name: 'Orders' }).getByRole('listitem').filter({ hasText: number });
      await expect(row).toContainText('not delivered');
    } finally {
      await shop.close();
      if (mug) await restock(browser, mug);
    }
  });

  test('the next order of a mobile number whose parcel was refused stands out', async ({ page, browser }) => {
    // two orders from two browsers: longer than most tests
    test.slow();
    const phone = newNumber();
    const first = await shopper(browser);
    const second = await shopper(browser);
    let mug = 0;
    try {
      mug = await addMug(first.page);
      await open(first.page, '/checkout');
      const before = await order(first.page, phone);

      // refused at the door while it was still with the courier
      await asSampleOwner(page);
      await send(page, before);
      await because(page, 'Refused at the door').check();
      await notDelivered(page).click();
      await expect(state(page)).toHaveText(/^Coming back/);

      // the same number orders again, from another browser
      await addMug(second.page);
      await open(second.page, '/checkout');
      const next = await order(second.page, phone);

      await page.goto(`${ADMIN}/orders`);
      await page.getByRole('searchbox').fill(next);
      await page.getByRole('button', { name: 'Find', exact: true }).click();
      const row = page.getByRole('list', { name: 'Orders' }).getByRole('listitem').filter({ hasText: next });
      await expect(row).toContainText('1 parcel refused before');
      await fine(page);

      await row.getByRole('link', { name: next, exact: true }).click();
      await expect(page.getByText('Please note: Another parcel for this mobile number came back: it was refused at the door.')).toBeVisible();
      await fine(page);

      // the first order itself is not marked: only the others of its number count
      await page.goto(`${ADMIN}/orders/${before}`);
      await expect(state(page)).toHaveText(/^Coming back/);
      await expect(page.getByText(/^Please note:/)).toHaveCount(0);
    } finally {
      await first.close();
      await second.close();
      if (mug) await restock(browser, mug);
    }
  });

  test('after 2 parcels to a number were refused, the shop calls before it packs the next', async ({ page, browser }) => {
    // four orders, two of them sent and refused: longer than most tests
    test.slow();
    const phone = newNumber();
    const shop = await shopper(browser);
    let mug = 0;
    try {
      const numbers: string[] = [];
      for (let i = 0; i < 4; i++) {
        const variant = await addMug(shop.page);
        mug ||= variant;
        await open(shop.page, '/checkout');
        numbers.push(await order(shop.page, phone));
      }
      const [first, second, third, fourth] = numbers;

      // both refused at the door; after the first, the next needs no call yet
      await asSampleOwner(page);
      for (const number of [first, second]) {
        await send(page, number);
        await because(page, 'Refused at the door').check();
        await notDelivered(page).click();
        await expect(state(page)).toHaveText(/^Coming back/);
      }

      // the list says to call first
      await page.goto(`${ADMIN}/orders`);
      await page.getByRole('searchbox').fill(third);
      await page.getByRole('button', { name: 'Find', exact: true }).click();
      const row = page.getByRole('list', { name: 'Orders' }).getByRole('listitem').filter({ hasText: third });
      await expect(row).toContainText('2 parcels refused before');
      await expect(row).toContainText('Call before packing');
      await fine(page);

      // no packing before the call: nothing chosen is said under the choice, then the shopper says yes
      await row.getByRole('link', { name: third, exact: true }).click();
      await expect(page.getByText(/so please call the shopper at .+ first\. Pack it only if they still want it\./)).toBeVisible();
      await expect(page.getByRole('button', { name: 'Mark as packed' })).toHaveCount(0);
      const save = page.getByRole('button', { name: 'Save what they said' });
      const yes = page.getByRole('radio', { name: 'Yes, they want it: it may be packed' });
      await save.click();
      await expect(page.getByText('Please say what the shopper said.')).toBeVisible();
      await expect(yes).toBeFocused();
      await fine(page);
      await yes.check();
      await save.click();
      await expect(page.getByText(/^The shopper said yes on the phone · /)).toBeVisible();
      await page.getByRole('button', { name: 'Mark as packed' }).click();
      await expect(state(page)).toHaveText(/^Packed/);
      await fine(page);

      // a no cancels the order, and its shopper reads why
      await page.goto(`${ADMIN}/orders/${fourth}`);
      await page.getByRole('radio', { name: 'No, they do not want it: cancel it, and they get a text' }).check();
      await save.click();
      await expect(state(page)).toHaveText(/^Cancelled · no cash to collect$/);
      await expect(
        page.getByText('Cancelled by the shop: You told us on the phone that you no longer want this order.'),
      ).toBeVisible();
      await expect(save).toHaveCount(0);
      await fine(page);

      await open(shop.page, `/orders/${fourth}`);
      await expect(
        shop.page.getByText('We are sorry, we had to cancel this order. You told us on the phone that you no longer want this order.'),
      ).toBeVisible();
    } finally {
      await shop.close();
      if (mug) await restock(browser, mug);
    }
  });
});
