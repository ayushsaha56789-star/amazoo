import { readFile } from 'node:fs/promises';

import type { Page } from '@playwright/test';

import { addMug, inbox, newNumber, order, restock, shown, useCode } from './buying';
import {
  bigEnoughToPress,
  expect,
  fitsTheScreen,
  heading,
  open,
  test,
  usableByEverybody,
} from './test';

// a wrong code is answered with a no
test.use({ expected: /status of 422/ });

/** Usable with a screen reader and by touch, and nothing sticks out of a small screen. */
async function fine(page: Page): Promise<void> {
  await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }));
  await usableByEverybody(page);
  await bigEnoughToPress(page);
  await fitsTheScreen(page);
}

/** Signs in on the account page, with the code from the test inbox. */
async function signIn(page: Page, number: string): Promise<void> {
  await open(page, '/account');
  await page.getByRole('textbox', { name: 'Mobile number' }).fill(number);
  await page.getByRole('button', { name: 'Send code' }).click();
  await useCode(page).click();
  await expect(heading(page)).toHaveText('Your account');
}

const textMe = (page: Page) => page.getByRole('button', { name: 'Text me a code to delete' });
const codeBox = (page: Page) => page.getByRole('textbox', { name: 'The code from the text' });

test('a shopper downloads what the shop keeps about them, and deletes their account with a texted code', async ({
  page,
}) => {
  test.slow();
  const number = newNumber();
  await signIn(page, number);

  // the copy is a file, named for the shop and the day
  const data = page.getByRole('region', { name: 'What we keep about you' });
  const downloading = page.waitForEvent('download');
  await data.getByRole('button', { name: 'Download a copy' }).click();
  const file = await downloading;
  // the message stays a few seconds only
  await expect(page.getByText('Your copy is downloading.')).toBeVisible();
  expect(file.suggestedFilename()).toMatch(/^[a-z0-9-]+-your-data-\d{4}-\d{2}-\d{2}\.json$/);
  const kept = JSON.parse(await readFile((await file.path())!, 'utf8'));
  expect(kept.account.phone).toContain(number);
  expect(kept.alsoKept).toHaveLength(3);

  // the page says what goes and what stays before anything happens
  await data.getByRole('link', { name: 'Delete your account' }).click();
  await expect(heading(page)).toHaveText('Delete your account');
  await expect(page.getByRole('heading', { name: 'What goes' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'What we keep all the same' })).toBeVisible();
  await expect(page.getByText(/kept for about 8 years/)).toBeVisible();
  await fine(page);

  await textMe(page).click();
  await expect(codeBox(page)).toBeFocused();
  await expect(page.getByText('We texted a code to')).toContainText(shown(number));
  const text = inbox(page).getByText(/^\d{6} /);
  await expect(text).toBeVisible();
  const code = /\d{6}/.exec((await text.textContent()) ?? '')![0];
  await fine(page);

  // a wrong code deletes nothing, and says so at its box
  await codeBox(page).fill(code === '000000' ? '111111' : '000000');
  await page.getByRole('button', { name: 'Delete my account' }).click();
  await expect(codeBox(page)).toHaveAttribute('aria-invalid', 'true');
  await expect(heading(page)).toHaveText('Delete your account');

  // typing the code alone deletes nothing: the button does
  await codeBox(page).fill(code);
  await expect(heading(page)).toHaveText('Delete your account');
  await page.getByRole('button', { name: 'Delete my account' }).click();
  await expect(heading(page)).toHaveText('Your account is deleted');
  await expect(heading(page)).toBeFocused();
  await expect(
    page.getByText('You are signed out on all your devices.', { exact: false }),
  ).toBeVisible();
  await fine(page);

  // the browser is a guest again, and the number starts afresh
  await open(page, '/account');
  await expect(heading(page)).toHaveText('Sign in');
  await open(page, '/account/delete');
  await expect(page.getByText('Please sign in first', { exact: false })).toBeVisible();
});

test('an account waits while an order of it is on its way', async ({ page, browser }) => {
  test.slow();
  const mug = await addMug(page);
  try {
    const number = newNumber();
    await open(page, '/checkout');
    const placed = await order(page, number);
    await signIn(page, number);

    await open(page, '/account/delete');
    await expect(
      page.getByText('An order of yours is on its way.', { exact: false }),
    ).toBeVisible();
    await expect(page.getByRole('link', { name: 'Your orders' })).toBeVisible();
    await expect(textMe(page)).toHaveCount(0);
    await fine(page);

    await open(page, `/orders/${placed}`);
    await page.getByRole('button', { name: 'Cancel order' }).click();
    await page.getByRole('button', { name: 'Yes, cancel it' }).click();
    await expect(page.getByRole('heading', { name: 'Cancelled' })).toBeVisible();

    await open(page, '/account/delete');
    await expect(textMe(page)).toBeVisible();
    await expect(page.getByText('An order of yours is on its way.', { exact: false })).toHaveCount(
      0,
    );
  } finally {
    await restock(browser, mug);
  }
});
