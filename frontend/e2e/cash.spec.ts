import type { Browser, Locator, Page } from '@playwright/test';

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

/** The shop packs the order, hands it to the courier, and the courier brings it and collects the cash. */
async function deliver(staff: Page, number: string): Promise<string> {
  const tracking = `SR${Date.now()}${Math.floor(Math.random() * 90 + 10)}`;
  await staff.goto(`${ADMIN}/orders/${number}`);
  await staff.getByRole('button', { name: 'Mark as packed' }).click();
  await staff.getByRole('textbox', { name: 'Parcel number (AWB)' }).fill(tracking);
  await staff.getByRole('button', { name: 'Handed to the courier' }).click();
  await staff.getByRole('button', { name: 'Out for delivery' }).click();
  await staff.getByRole('button', { name: 'Delivered, cash collected' }).click();
  await expect(staff.getByText('Nothing more to do.')).toBeVisible();
  return tracking;
}

/** The bar at the bottom that says what just happened. */
const bar = (page: Page) => page.locator('ui-message-bar');

const list = (page: Page, name: string) => page.getByRole('link', { name: new RegExp(`^${name} \\d+$`) });

/** Looks for one parcel in the list that is open. */
async function find(page: Page, words: string): Promise<void> {
  await page.getByRole('searchbox').fill(words);
  await page.getByRole('button', { name: 'Find', exact: true }).click();
  await expect(page.getByRole('status').filter({ hasText: /^(1 parcel|Nothing found)/ })).toBeVisible();
}

const parcel = (page: Page, number: string) =>
  page.getByRole('list', { name: 'Parcels' }).getByRole('listitem').filter({ hasText: number });

/** One amount of a parcel, such as what was expected or what is still open. */
const amount = (row: Locator, name: string) =>
  row.locator('.money > div').filter({ has: row.page().locator('dt', { hasText: new RegExp(`^${name}$`) }) }).locator('dd');

/** "₹1,249.50" and "−₹50" as numbers. */
const rupees = (shown: string | null | undefined): number =>
  shown ? Number(shown.trim().replace('−', '-').replace(/[₹,]/g, '')) : 0;

/**
 * The sums at the top add up as the page says: what was expected at the doors is what was received, settled, waiting
 * and missing, less what was paid too much. Others change the shop at the same time, so only one answer is compared
 * with itself.
 */
async function addsUp(page: Page): Promise<void> {
  const sums = await page.locator('dl.facts > div').evaluateAll((rows) =>
    Object.fromEntries(rows.map((r) => [r.querySelector('dt')?.textContent?.trim(), r.querySelector('dd')?.textContent])),
  );
  const parts = ['Received from couriers', 'Settled by a person', 'Waiting for the courier', 'Missing'];
  const together = parts.reduce((sum, name) => sum + rupees(sums[name]), 0) - rupees(sums['Paid too much, not settled yet']);
  expect(rupees(sums['Expected at the doors'])).toBeCloseTo(together, 2);
}

/** A bank's reference that no other payment has. */
const utr = () => `UTR${Date.now()}${Math.floor(Math.random() * 900 + 100)}`;

const field = (page: Page, name: string) => page.getByRole('textbox', { name, exact: true });

test.describe('the cash that couriers collect', () => {
  // the mistakes are said by the server, and the browser notes each of those answers
  test.use({ expected: /\b422\b/ });

  test('a courier pays the cash of two parcels: one is settled, and what came short of the other is closed with why', async ({
    page,
    browser,
  }) => {
    // two orders from the cart to the courier's money: longer than most tests, more so on a busy machine
    test.slow();
    const shop = await shopper(browser);
    let mug = 0;
    try {
      mug = await addMug(shop.page);
      await open(shop.page, '/checkout');
      const first = await order(shop.page, newNumber());
      await addMug(shop.page);
      await open(shop.page, '/checkout');
      const second = await order(shop.page, newNumber());

      await asSampleOwner(page);
      const tracking = await deliver(page, first);
      await deliver(page, second);

      // both wait for the courier's money: the cash collected at the door is all still open
      await open(page, `${ADMIN}/cash?list=waiting`);
      await expect(page.getByRole('heading', { level: 1 })).toHaveText('Cash');
      await expect(list(page, 'Waiting for the courier')).toHaveAttribute('aria-current', 'page');
      await find(page, first);
      const waiting = parcel(page, first);
      await expect(waiting).toContainText(`Delivered`);
      await expect(waiting).toContainText(`by Shiprocket, ${tracking}`);
      const cash = rupees(await amount(waiting, 'Expected').textContent());
      expect(cash).toBeGreaterThan(0);
      await expect(amount(waiting, 'Received')).toHaveText('₹0');
      await expect(amount(waiting, 'Open')).toHaveText(await amount(waiting, 'Expected').innerText());
      await expect(waiting.getByRole('button', { name: 'Close the difference' })).toHaveCount(0);
      await addsUp(page);
      await fine(page);

      // the courier pays both into the bank, but ₹48 short for the second: as its list and the bank's statement say it
      await list(page, 'Payments').click();
      await expect(page.getByRole('heading', { name: 'Write down a payment from a courier' })).toBeVisible();
      await expect(field(page, 'Who paid')).toHaveValue('Shiprocket');
      const reference = utr();
      const came = 2 * cash - 48;
      await field(page, "The bank's reference (UTR)").fill(reference.toLowerCase());
      await field(page, 'How much came, in rupees').fill(`₹${came.toLocaleString('en-IN')}`);
      await field(page, "The courier's list").fill(`${tracking.toLowerCase()}, ₹${cash}\n\n${second}  Rs. ${cash - 48}/-`);
      await page.getByRole('button', { name: 'Write it down' }).click();
      const total = `₹${came.toLocaleString('en-IN')}`;
      await expect(bar(page)).toContainText(
        `Written down: ${total} for 2 parcels. 1 is settled, and 1 is on the Missing list: what came for it is not what was expected.`,
      );
      // the reference and the list are for this payment only; who paid stays for the next one
      await expect(field(page, "The bank's reference (UTR)")).toHaveValue('');
      await expect(field(page, "The courier's list")).toHaveValue('');
      await expect(field(page, 'Who paid')).toHaveValue('Shiprocket');

      const payment = page.getByRole('list', { name: 'Payments written down' }).getByRole('listitem').filter({ hasText: reference });
      await expect(payment).toContainText(total);
      await expect(payment).toContainText(/From Shiprocket, paid on \d{1,2} [A-Z][a-z]+ \d{4}/);
      await payment.getByText('2 parcels', { exact: true }).click();
      await expect(payment.getByRole('listitem').filter({ hasText: first })).toContainText('settled');
      await expect(payment.getByRole('listitem').filter({ hasText: second })).toContainText('₹48 still open');
      await addsUp(page);
      await fine(page);

      // what came short is missing, until somebody closes it with the reason
      await list(page, 'Missing').click();
      await find(page, second);
      const short = parcel(page, second);
      await expect(short).toContainText('₹48 did not come.');
      await expect(amount(short, 'Received')).toHaveText(`₹${cash - 48}`);
      await expect(amount(short, 'Open')).toHaveText('₹48');
      await short.getByRole('button', { name: 'Close the difference' }).click();
      const why = page.getByRole('textbox', { name: 'Why is it closed?' });
      await expect(why).toBeFocused();
      await fine(page);
      await short.getByRole('button', { name: 'Cancel' }).click();
      await expect(short.getByRole('button', { name: 'Close the difference' })).toBeFocused();

      await short.getByRole('button', { name: 'Close the difference' }).click();
      await short.getByRole('button', { name: 'Close the ₹48 open' }).click();
      await expect(short.getByText('Please write why.')).toBeVisible();
      await expect(why).toBeFocused();
      await why.fill("Shiprocket's list was short by ₹48; their note says the shopper paid it to the driver by UPI.");
      await short.getByRole('button', { name: 'Close the ₹48 open' }).click();
      await expect(bar(page)).toContainText(`Closed: ₹48 of order ${second} will not come from the courier.`);
      await expect(page.getByRole('status').filter({ hasText: 'Nothing found. Please try other words.' })).toBeVisible();

      // both are settled now: one with all its cash, the other with what a person closed
      await list(page, 'Settled').click();
      await find(page, second);
      const closed = parcel(page, second);
      await expect(amount(closed, 'Settled')).toHaveText('₹48');
      await expect(amount(closed, 'Open')).toHaveCount(0);
      await find(page, first);
      await expect(amount(parcel(page, first), 'Received')).toHaveText(`₹${cash}`);
      await expect(amount(parcel(page, first), 'Settled')).toHaveCount(0);
      await addsUp(page);
    } finally {
      await shop.close();
      if (mug) await restock(browser, mug);
    }
  });

  test("a courier's payment with mistakes is refused, each at its place, and nothing is written down", async ({
    page,
  }) => {
    await asSampleOwner(page);
    await open(page, `${ADMIN}/cash?list=payments`);
    const write = page.getByRole('button', { name: 'Write it down' });

    // nothing written: each empty box says what it needs, and the first gets the focus
    await write.click();
    await expect(page.getByText("Please write the bank's reference (UTR).")).toBeVisible();
    await expect(page.getByText('Please write how much came into the bank.')).toBeVisible();
    await expect(page.getByText("Please write the parcels of the courier's list, one a line.")).toBeVisible();
    await expect(field(page, "The bank's reference (UTR)")).toBeFocused();
    await fine(page);

    await field(page, "The bank's reference (UTR)").fill('12');
    await field(page, 'How much came, in rupees').fill('1,249');
    await field(page, "The courier's list").fill('SR1 1249');
    await write.click();
    await expect(page.getByText(/^A bank's reference \(UTR\) has 6 to 35 letters and digits/)).toBeVisible();

    await field(page, "The bank's reference (UTR)").fill(utr());
    await write.click();
    await expect(page.getByText(/^Line 1 is not a parcel and its cash\. Please write one parcel a line/)).toBeVisible();
    await expect(field(page, "The courier's list")).toBeFocused();

    const tomorrow = new Date(Date.now() + 36 * 3600_000).toLocaleDateString('en-CA', { timeZone: 'Asia/Kolkata' });
    await page.getByLabel('The day it came into the bank').fill(tomorrow);
    await field(page, "The courier's list").fill('ZZ90000000001 1249');
    await write.click();
    await expect(page.getByText('This day has not come yet. Please choose the day the money came into the bank.')).toBeVisible();

    const today = new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Kolkata' });
    await page.getByLabel('The day it came into the bank').fill(today);
    await write.click();
    await expect(page.getByText('Line 1: no order or parcel has the number ZZ90000000001.')).toBeVisible();
    await fine(page);
  });
});
