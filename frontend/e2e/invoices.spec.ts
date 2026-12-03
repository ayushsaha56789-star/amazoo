import { readFile } from 'node:fs/promises';

import type { Browser, Page } from '@playwright/test';

import { ADMIN, asSampleOwner } from './admin';
import { addMug, newNumber, order, restock } from './buying';
import { bigEnoughToPress, expect, fitsTheScreen, open, test, usableByEverybody } from './test';

/** The admin website as the sample owner, in a browser of its own. */
async function desk(browser: Browser): Promise<{ staff: Page; close: () => Promise<void> }> {
  const context = await browser.newContext();
  const staff = await context.newPage();
  await asSampleOwner(staff);
  return { staff, close: () => context.close() };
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

const invoiceLink = (page: Page) => page.getByRole('link', { name: 'Download the invoice (PDF)' });
const labelLink = (page: Page) => page.getByRole('link', { name: 'Download the label (PDF)' });
const anInvoice = /^invoice-[A-Z0-9]{1,4}-\d\d-\d\d-\d{6}\.pdf$/;

test('a packed order has its invoice and the label of its parcel, and its shopper downloads the invoice', async ({
  page,
  browser,
}) => {
  const mug = await addMug(page);
  const admin = await desk(browser);
  const { staff } = admin;
  try {
    await open(page, '/checkout');
    const number = await order(page, newNumber());

    // before it is packed there is no invoice yet
    await open(page, `/orders/${number}`);
    await expect(page.getByRole('button', { name: 'Cancel order' })).toBeVisible();
    await expect(invoiceLink(page)).toHaveCount(0);

    await staff.goto(`${ADMIN}/orders/${number}`);
    await expect(
      staff.getByText('Marking it as packed makes its invoice and the label of its parcel, to print.'),
    ).toBeVisible();
    await staff.getByRole('button', { name: 'Mark as packed' }).click();
    await expect(staff.getByRole('heading', { name: 'Papers to print' })).toBeVisible();
    const said = staff.getByText('The invoice goes in the box, the label on it: 4 by 6 inches, for a label printer.');
    await expect(said).toContainText(/^\s*Invoice [A-Z0-9]{1,4}\/\d\d-\d\d\/\d{6}\.\s/);
    const invoice = /[A-Z0-9]{1,4}\/\d\d-\d\d\/\d{6}/.exec((await said.textContent()) ?? '')![0];
    const file = `invoice-${invoice.replaceAll('/', '-')}.pdf`;
    expect(await saved(staff, 'Download the invoice (PDF)')).toBe(file);
    expect(await saved(staff, 'Download the label (PDF)')).toBe(`label-${number}.pdf`);
    await usableByEverybody(staff);
    await bigEnoughToPress(staff);
    await fitsTheScreen(staff);

    // the shopper finds the same invoice on the page of the order
    await page.reload();
    expect(await saved(page, 'Download the invoice (PDF)')).toBe(file);
    await usableByEverybody(page);
    await bigEnoughToPress(page);
    await fitsTheScreen(page);
  } finally {
    await admin.close();
    await restock(browser, mug);
  }
});

test('an order cancelled after packing keeps its invoice, marked cancelled, and has no label to print', async ({
  page,
  browser,
}) => {
  const mug = await addMug(page);
  const admin = await desk(browser);
  const { staff } = admin;
  try {
    await open(page, '/checkout');
    const number = await order(page, newNumber());

    await staff.goto(`${ADMIN}/orders/${number}`);
    await staff.getByRole('button', { name: 'Mark as packed' }).click();
    await expect(labelLink(staff)).toBeVisible();
    await staff
      .getByRole('textbox', { name: 'Cancel it? Write why: the shopper reads this in a text.' })
      .fill('The mug broke while it was packed.');
    await staff.getByRole('button', { name: 'Cancel the order' }).click();
    await expect(staff.getByText('It stays, marked cancelled: the order was cancelled after packing.')).toBeVisible();
    await expect(labelLink(staff)).toHaveCount(0);
    const file = await saved(staff, 'Download the invoice (PDF)');
    expect(file).toMatch(anInvoice);

    await open(page, `/orders/${number}`);
    await expect(page.getByRole('heading', { name: 'Cancelled' })).toBeVisible();
    expect(await saved(page, 'Download the invoice (PDF)')).toBe(file);
  } finally {
    await admin.close();
    await restock(browser, mug);
  }
});
