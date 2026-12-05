import type { Page } from '@playwright/test';

import { bigEnoughToPress, expect, fitsTheScreen, heading, open, test, usableByEverybody } from './test';

/** Usable with a screen reader and by touch, and nothing sticks out of a small screen. */
async function fine(page: Page): Promise<void> {
  // the menu stays at the top of a big screen, and a link half under it would be measured as too small
  await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }));
  await usableByEverybody(page);
  await bigEnoughToPress(page);
  await fitsTheScreen(page);
}

/** Opens one of the shop's rules from the foot of the home page, as a shopper would. */
async function fromTheFoot(page: Page, name: string): Promise<void> {
  await open(page, '/');
  await page.getByRole('contentinfo').getByRole('link', { name }).click();
  await expect(heading(page)).toHaveText(name);
  await expect(page).toHaveTitle(new RegExp(`^${name} - `));
  await expect(page.getByText(/Last changed on \d{1,2} [A-Z][a-z]+ \d{4}\./)).toBeVisible();
}

test('delivery and returns say what costs what, with the numbers of the shop', async ({ page }) => {
  await fromTheFoot(page, 'Delivery and returns');
  for (const name of ['Delivery', 'Paying', 'Cancelling', 'Sending things back', 'Your money back']) {
    await expect(page.getByRole('region', { name })).toBeVisible();
  }
  await expect(page.getByRole('region', { name: 'Delivery' })).toContainText(
    /Delivery costs ₹[\d,.]+ for an order, and nothing when its items come to ₹[\d,.]+ or more\.|Delivery is free\./,
  );
  await expect(page.getByRole('region', { name: 'Paying' })).toContainText(/Cash on delivery is for orders up to ₹[\d,]+\./);
  const back = page.getByRole('region', { name: 'Sending things back' });
  await expect(back).toContainText('A courier collects the things from your door, and you pay nothing for that.');
  await expect(back).toContainText('Even those can come back within 7 days when they arrive damaged, wrong, or different');
  await expect(page.getByRole('region', { name: 'Your money back' })).toContainText(
    'The delivery charge comes back too when the mistake was ours',
  );
  await fine(page);

  // to the other rules from its foot
  await page.locator('.also').getByRole('link', { name: 'Terms of use' }).click();
  await expect(heading(page)).toHaveText('Terms of use');
});

test('the terms say who may order, and the limits of the shop', async ({ page }) => {
  await fromTheFoot(page, 'Terms of use');
  for (const name of ['Who sells', 'Your account', 'Prices and orders', 'Using the shop fairly', 'Your rights']) {
    await expect(page.getByRole('region', { name })).toBeVisible();
  }
  await expect(page.getByRole('region', { name: 'Your account' })).toContainText(
    'You need to be 18 or over to order. A parent or guardian can order for a child, with their own number.',
  );
  const orders = page.getByRole('region', { name: 'Prices and orders' });
  await expect(orders).toContainText(/An order may have up to \d+ of one thing\./);
  await expect(orders).toContainText(/Cash on delivery is for orders up to ₹[\d,]+\./);
  await expect(page.getByRole('region', { name: 'Your rights' })).toContainText('National Consumer Helpline on 1915');
  await fine(page);
});

test('privacy says what is kept, why, for how long, and how to have it shown or deleted', async ({ page }) => {
  await fromTheFoot(page, 'Privacy');
  for (const name of [
    'Who keeps it',
    'What we keep, and why',
    'How long we keep it',
    'Who else sees it',
    'What we keep in your browser',
    'How we keep it safe',
    'Your rights',
    'If something leaks',
    'Children',
    'Questions and complaints',
  ]) {
    await expect(page.getByRole('region', { name })).toBeVisible();
  }
  await expect(page.getByRole('region', { name: 'Who else sees it' })).toContainText('We never sell what we keep');
  const rights = page.getByRole('region', { name: 'Your rights' });
  await expect(rights).toContainText('To have it deleted, except what the law asks us to keep.');
  await expect(rights.getByRole('link', { name: 'download it in Your account' })).toHaveAttribute('href', '/account');
  await expect(rights.getByRole('link', { name: 'delete your account' })).toHaveAttribute('href', '/account/delete');
  await expect(rights.getByRole('link', { name: 'write to us' })).toHaveAttribute('href', '/complaints/new');
  await expect(page.getByRole('region', { name: 'How long we keep it' })).toContainText('up to 13 months');
  await expect(page.getByRole('region', { name: 'If something leaks' })).toContainText('we tell you without delay');
  // the grievance officer as the owner wrote them, or that they come before the shop opens
  await expect(page.getByRole('region', { name: 'Questions and complaints' })).toContainText(
    /Grievance officer|come there before the shop opens/,
  );
  await fine(page);

  // the page also comes whole from the server, before any script runs
  const made = await page.request.get('/privacy');
  expect(made.status()).toBe(200);
  expect(await made.text()).toContain('What we keep, and why');
});

test('a product says its own days to send it back', async ({ page }) => {
  await open(page, '/p/chai-mug-320-ml');
  await expect(
    page.getByText(/^(Can be sent back within \d+ days? of delivery\.|Cannot be sent back, unless it arrives damaged, wrong, or different from its photos\.)$/),
  ).toBeVisible();
});
