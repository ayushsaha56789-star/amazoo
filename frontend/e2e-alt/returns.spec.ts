import { readFile } from 'node:fs/promises';

import type { Browser, Page } from '@playwright/test';

import { ADMIN, asSampleOwner } from './admin';
import { addMug, newNumber, order, restock, useCode } from './buying';
import { bigEnoughToPress, expect, fitsTheScreen, heading, open, test, usableByEverybody } from './test';

// a whole return, from the order to its credit note, has many steps: on a busy laptop or on GitHub it can take longer
// than the 30 seconds a test has
test.describe.configure({ timeout: 90_000 });

/** The admin website as the sample owner, in a browser of its own. */
async function desk(browser: Browser): Promise<{ staff: Page; close: () => Promise<void> }> {
  const context = await browser.newContext();
  const staff = await context.newPage();
  await asSampleOwner(staff);
  return { staff, close: () => context.close() };
}

/** The shop packs the order, hands it to the courier, and the courier brings it: the way the admin pages do it. */
async function deliver(staff: Page, number: string): Promise<void> {
  await staff.goto(`${ADMIN}/orders/${number}`);
  await staff.getByRole('button', { name: 'Mark as packed' }).click();
  await staff.getByRole('textbox', { name: 'Parcel number (AWB)' }).fill(`SR${Date.now()}`.slice(0, 14));
  await staff.getByRole('button', { name: 'Handed to the courier' }).click();
  await staff.getByRole('button', { name: 'Out for delivery' }).click();
  await staff.getByRole('button', { name: 'Delivered, cash collected' }).click();
  await expect(staff.getByText('Nothing more to do.')).toBeVisible();
}

const sentence = (page: Page) => page.locator('.total');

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

/**
 * A guest signs in with the number of the order first, as its page asks, and is back at the order: a browser that
 * others use too does not say where the money goes.
 */
async function signInToSendBack(page: Page, number: string): Promise<void> {
  await page.getByRole('link', { name: 'Sign in to send things back' }).click();
  await expect(heading(page)).toHaveText('Sign in');
  await page.getByRole('button', { name: 'Send code' }).click();
  await useCode(page).click();
  await expect(heading(page)).toHaveText(`Order ${number}`);
}

test('a shopper sends a thing back, and the shop collects it, checks it and sends the money', async ({
  page,
  browser,
}) => {
  const mug = await addMug(page);
  const admin = await desk(browser);
  try {
    await open(page, '/checkout');
    const number = await order(page, newNumber());
    await deliver(admin.staff, number);

    await open(page, `/orders/${number}`);
    await expect(page.getByRole('heading', { name: 'Send things back' })).toBeVisible();
    // as a guest, the button to start is not there yet: only the account of the order says where the money goes
    await expect(page.getByText('First sign in with the number of this order', { exact: false })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Send things back' })).toHaveCount(0);
    await usableByEverybody(page);
    await signInToSendBack(page, number);
    await page.getByRole('button', { name: 'Send things back' }).click();
    // the only thing of the order is ticked already, and the money is said before anything is confirmed
    await expect(page.getByRole('checkbox', { name: /Chai mug, 320 ml/ })).toBeChecked();
    await expect(sentence(page)).toHaveText('We send ₹249 back when the things are back with us and checked. Choose where it goes.');
    await page.getByRole('combobox', { name: /Why\?/ }).selectOption({ label: 'It came broken or damaged' });
    await page.getByRole('textbox', { name: /Anything to add\?/ }).fill('The handle came off.');
    await page.getByRole('radio', { name: 'UPI ID' }).check();
    await page.getByRole('textbox', { name: 'UPI ID' }).fill('asha.rao@okaxis');
    await expect(sentence(page)).toHaveText(
      'We send ₹249 to the UPI ID asha.rao@okaxis when the things are back with us and checked.',
    );
    await usableByEverybody(page);
    await bigEnoughToPress(page);
    await fitsTheScreen(page);

    await page.getByRole('button', { name: 'Confirm the return' }).click();
    await expect(page.getByRole('heading', { name: 'Your return is asked for' })).toBeVisible();
    await expect(page.getByText('When the things are back with us and checked, we send ₹249 to your UPI ID as***@okaxis.')).toBeVisible();
    // once sent, the whole UPI ID is nowhere in the page
    await expect(page.locator('body')).not.toContainText('asha.rao@okaxis');
    await expect(page.getByRole('button', { name: 'Stop the return' })).toBeVisible();

    const { staff } = admin;
    await staff.goto(`${ADMIN}/returns`);
    await staff.getByRole('searchbox').fill(number);
    await staff.getByRole('button', { name: 'Find' }).click();
    await staff.getByRole('link', { name: number, exact: true }).click();
    await expect(staff.getByText('It came broken or damaged', { exact: false })).toBeVisible();
    await expect(staff.getByText('The handle came off.')).toBeVisible();
    await staff.getByRole('textbox', { name: 'Pickup number (AWB)' }).fill(`RT${Date.now()}`.slice(0, 14));
    await staff.getByRole('button', { name: 'Pickup booked' }).click();
    await expect(staff.getByText('Being collected', { exact: true })).toBeVisible();

    await page.reload();
    await expect(page.getByRole('heading', { name: 'A courier collects your return' })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Stop the return' })).toHaveCount(0);

    // the handle came off: the mistake was the shop's, so the delivery charge goes back too
    await staff.getByRole('checkbox', { name: /Give the delivery charge of ₹49 back too/ }).check();
    await staff.getByRole('button', { name: 'Back and fine: on the shelf again' }).click();
    await expect(staff.getByText('To refund', { exact: true })).toBeVisible();
    await expect(staff.getByText('₹298 back to the UPI ID as***@okaxis')).toBeVisible();
    await staff.getByRole('button', { name: 'Show where the money goes' }).click();
    await expect(staff.getByRole('group', { name: 'Where the money goes' })).toContainText('asha.rao@okaxis');
    await staff.getByRole('textbox', { name: "The bank's reference (UTR) of the money sent" }).fill(`UTR${Date.now()}`);
    await staff.getByRole('button', { name: 'Money sent' }).click();
    await expect(staff.getByText('Refunded', { exact: true })).toBeVisible();
    // the money is sent: the whole UPI ID is gone from the page, and from the shop
    await expect(staff.locator('body')).not.toContainText('asha.rao@okaxis');
    // and the return has its credit note, which lowers the invoice by what came back
    await expect(staff.getByText(/Credit note CN\/\d\d-\d\d\/\d{6}, made when the money was sent\./)).toBeVisible();
    expect(await saved(staff, 'Download the credit note (PDF)')).toMatch(aCreditNote);

    await page.reload();
    await expect(page.getByRole('heading', { name: 'Your money is sent back' })).toBeVisible();
    await expect(page.getByText('We sent ₹298 to your UPI ID as***@okaxis.')).toBeVisible();
    expect(await saved(page, 'Download the credit note of your return (PDF)')).toMatch(aCreditNote);
  } finally {
    await admin.close();
    await restock(browser, mug);
  }
});

test.describe('mistakes', () => {
  // a form sent with a box wrong is answered with a no, and the browser reports the answer
  test.use({ expected: /status of 422/ });

  test('the form says what is wrong at its box, and a return can be stopped until a courier comes', async ({
    page,
    browser,
  }) => {
    const mug = await addMug(page);
    const admin = await desk(browser);
    try {
      await open(page, '/checkout');
      const number = await order(page, newNumber());
      await deliver(admin.staff, number);

      await open(page, `/orders/${number}`);
      await signInToSendBack(page, number);
      await page.getByRole('button', { name: 'Send things back' }).click();
      await page.getByRole('button', { name: 'Confirm the return' }).click();
      await expect(page.getByText('Please choose where the money goes.')).toBeVisible();
      await expect(page.locator('#back-refundTo')).toBeFocused();

      await page.getByRole('radio', { name: 'Bank account' }).check();
      await page.getByRole('textbox', { name: 'Account number', exact: true }).fill('123456789012');
      await page.getByRole('textbox', { name: 'Account number again' }).fill('123456789013');
      await page.getByRole('textbox', { name: 'IFSC of the branch' }).fill('sbin0001234');
      await page.getByRole('textbox', { name: 'Name on the account' }).fill('Asha Rao');
      await expect(sentence(page)).toHaveText(
        'We send ₹249 to the bank account ending 9012 when the things are back with us and checked.',
      );
      await page.getByRole('button', { name: 'Confirm the return' }).click();
      const again = page.getByRole('textbox', { name: 'Account number again' });
      await expect(again).toBeFocused();
      await expect(again).toHaveAccessibleDescription('The two account numbers are not the same. Please type it again.');
      await again.fill('123456789012');
      await page.getByRole('button', { name: 'Confirm the return' }).click();
      await expect(page.getByRole('heading', { name: 'Your return is asked for' })).toBeVisible();
      await expect(page.getByText('to your bank account ending 9012', { exact: false })).toBeVisible();
      await usableByEverybody(page);

      await page.getByRole('button', { name: 'Stop the return' }).click();
      await page.getByRole('button', { name: 'No, send them back' }).click();
      await page.getByRole('button', { name: 'Stop the return' }).click();
      await page.getByRole('button', { name: 'Yes, stop it' }).click();
      await expect(page.getByText('Your return is stopped. You keep the things.')).toBeVisible();
      // within the 7 days it may be asked for again
      await expect(page.getByRole('button', { name: 'Send things back' })).toBeVisible();

      await admin.staff.goto(`${ADMIN}/returns/${number}`);
      await expect(admin.staff.getByText('Stopped', { exact: true })).toBeVisible();
      await expect(admin.staff.getByText('no money goes back', { exact: false })).toBeVisible();
      await expect(admin.staff.getByRole('heading', { name: 'Money back' })).toHaveCount(0);
      await expect(admin.staff.getByText('Stopped by the shopper', { exact: false })).toBeVisible();
    } finally {
      await admin.close();
      await restock(browser, mug);
    }
  });
});
