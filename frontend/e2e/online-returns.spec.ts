import { readFile } from 'node:fs/promises';

import type { Browser, Page } from '@playwright/test';

import { ADMIN, asSampleOwner } from './admin';
import { addMug, confirming, fillIn, newNumber, placeOrder, restock, useCode } from './buying';
import { bigEnoughToPress, expect, fitsTheScreen, heading, open, test, usableByEverybody } from './test';

/** The shop itself: the pretend gateway sends the shopper back to the order's page here. */
const SHOP = 'http://localhost:4200';

/** The admin website as the sample owner, in a browser of its own. */
async function desk(browser: Browser): Promise<{ staff: Page; close: () => Promise<void> }> {
  const context = await browser.newContext();
  const staff = await context.newPage();
  await asSampleOwner(staff);
  return { staff, close: () => context.close() };
}

/**
 * At the checkout: paying online, where it goes, the code from the text, and the pretend gateway's page, which takes
 * the money; then back at the order's own page, paid. Says the number of the order.
 */
async function paidOnline(page: Page, phone: string): Promise<string> {
  await page.getByRole('radio', { name: /^Pay online now/ }).check();
  await fillIn(page, phone);
  await placeOrder(page).click();
  await expect(confirming(page)).toBeVisible();
  await useCode(page).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Pretend payment' })).toBeVisible();
  const said = page.getByText(/^Order \d{3}-\d{3}-\d{3,}: ₹298$/);
  await expect(said).toBeVisible();
  const number = /\d{3}-\d{3}-\d{3,}/.exec((await said.textContent()) ?? '')![0];
  await page.getByRole('button', { name: 'Pay ₹298' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Paid' })).toBeVisible();
  await page.getByRole('link', { name: 'Back to the shop' }).click();
  await expect(page).toHaveURL(`${SHOP}/orders/${number}`);
  await expect(page.getByText('Paid ₹298 online: there is nothing to pay when the parcel comes.')).toBeVisible({
    timeout: 15_000,
  });
  return number;
}

/** The shop packs the order, hands it to the courier, and the courier brings it: there is no cash to collect. */
async function deliver(staff: Page, number: string): Promise<void> {
  await staff.goto(`${ADMIN}/orders/${number}`);
  await staff.getByRole('button', { name: 'Mark as packed' }).click();
  await staff.getByRole('textbox', { name: 'Parcel number (AWB)' }).fill(`SR${Date.now()}`.slice(0, 14));
  await staff.getByRole('button', { name: 'Handed to the courier' }).click();
  await staff.getByRole('button', { name: 'Out for delivery' }).click();
  await staff.getByRole('button', { name: 'Delivered', exact: true }).click();
  await expect(staff.getByText('Nothing more to do.')).toBeVisible();
}

/** Presses a link that downloads a paper, checks that what comes is a PDF, and says the name it is saved with. */
async function saved(page: Page, link: string): Promise<string> {
  const coming = page.waitForEvent('download');
  await page.getByRole('link', { name: link }).click();
  const file = await coming;
  const bytes = await readFile(await file.path());
  expect(bytes.subarray(0, 5).toString('latin1')).toBe('%PDF-');
  return file.suggestedFilename();
}

const aCreditNote = /^credit-note-CN-\d\d-\d\d-\d{6}\.pdf$/;

test('things sent back from an order paid online get their money back to how it was paid, by themselves', async ({
  page,
  browser,
}) => {
  // the money goes back at the shop's next look at the gateway, once a minute
  test.setTimeout(240_000);
  const mug = await addMug(page);
  const admin = await desk(browser);
  try {
    await open(page, '/checkout');
    const number = await paidOnline(page, newNumber());
    await deliver(admin.staff, number);

    await open(page, `/orders/${number}`);
    await expect(page.getByRole('heading', { name: 'Send things back' })).toBeVisible();
    await expect(
      page.getByText('A courier collects them, and the money goes back to how you paid.', { exact: false }),
    ).toBeVisible();
    // a guest signs in with the number of the order first: a browser that others use too sends nothing back
    await expect(page.getByText('so that only you can send its things back', { exact: false })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Send things back' })).toHaveCount(0);
    await page.getByRole('link', { name: 'Sign in to send things back' }).click();
    await expect(heading(page)).toHaveText('Sign in');
    await page.getByRole('button', { name: 'Send code' }).click();
    await useCode(page).click();
    await expect(heading(page)).toHaveText(`Order ${number}`);

    await page.getByRole('button', { name: 'Send things back' }).click();
    await expect(page.getByRole('checkbox', { name: /Chai mug, 320 ml/ })).toBeChecked();
    // nothing to type for the money: it goes back to how it was paid
    await expect(
      page.getByText('Back to how you paid. Your bank shows it within 5 to 7 working days after we send it.'),
    ).toBeVisible();
    await expect(page.getByRole('radio', { name: 'UPI ID' })).toHaveCount(0);
    await expect(page.locator('.total')).toHaveText(
      'We send ₹249 back to how you paid when the things are back with us and checked.',
    );
    await page.getByRole('combobox', { name: /Why\?/ }).selectOption({ label: 'It came broken or damaged' });
    await usableByEverybody(page);
    await bigEnoughToPress(page);
    await fitsTheScreen(page);
    await page.getByRole('button', { name: 'Confirm the return' }).click();
    await expect(page.getByRole('heading', { name: 'Your return is asked for' })).toBeVisible();
    await expect(
      page.getByText('When the things are back with us and checked, we send ₹249 back to how you paid.'),
    ).toBeVisible();

    const { staff } = admin;
    await staff.goto(`${ADMIN}/returns/${number}`);
    await expect(staff.getByText('₹249 goes back online, to how it was paid', { exact: false })).toBeVisible();
    await expect(staff.getByText('Back online, to how the order was paid', { exact: false })).toBeVisible();
    await staff.getByRole('textbox', { name: 'Pickup number (AWB)' }).fill(`RT${Date.now()}`.slice(0, 14));
    await staff.getByRole('button', { name: 'Pickup booked' }).click();
    await expect(staff.getByText('Being collected', { exact: true })).toBeVisible();

    // it came broken: the mistake was the shop's, so the delivery charge goes back too
    await staff.getByRole('checkbox', { name: /Give the delivery charge of ₹49 back too/ }).check();
    await staff.getByRole('button', { name: 'Back and fine: on the shelf again' }).click();
    await expect(staff.getByText('To refund', { exact: true })).toBeVisible();
    // nobody sends this money, nor sees where it goes: it is on its way back by itself
    const next = staff.getByRole('region', { name: 'Next step' });
    await expect(next).toContainText(
      '₹298 goes back online by itself, to how the order was paid: nothing to send by hand.',
    );
    await expect(next.getByRole('link', { name: 'Online payments' })).toHaveAttribute('href', '/payments');
    await expect(staff.getByRole('button', { name: 'Show where the money goes' })).toHaveCount(0);
    await expect(staff.getByRole('button', { name: 'Money sent' })).toHaveCount(0);
    await usableByEverybody(staff);

    // the gateway sent it: the return is over, with its credit note
    await expect(async () => {
      await staff.reload();
      await expect(staff.getByText('Refunded', { exact: true })).toBeVisible({ timeout: 3_000 });
    }).toPass({ timeout: 120_000, intervals: [5_000] });
    await expect(staff.getByText('₹298 sent back online, to how it was paid', { exact: false })).toBeVisible();
    await expect(
      staff.getByText(/Money sent back online, the shop's number of the refund R[A-Z2-9]{15}/),
    ).toBeVisible();
    await expect(staff.getByText(/Credit note CN\/\d\d-\d\d\/\d{6}, made when the money was sent\./)).toBeVisible();
    expect(await saved(staff, 'Download the credit note (PDF)')).toMatch(aCreditNote);

    await page.reload();
    await expect(page.getByRole('heading', { name: 'Your money is sent back' })).toBeVisible();
    await expect(page.getByText('We sent ₹298 back to how you paid.')).toBeVisible();
    await expect(page.getByText('Your bank shows it within 5 to 7 working days.')).toBeVisible();
    await expect(page.getByText("The bank's reference", { exact: false })).toHaveCount(0);
    expect(await saved(page, 'Download the credit note of your return (PDF)')).toMatch(aCreditNote);
    await usableByEverybody(page);
  } finally {
    await admin.close();
    await restock(browser, mug);
  }
});
