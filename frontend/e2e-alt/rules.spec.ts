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

test('how we sort says what decides the order of what a search finds, the most important first', async ({ page }) => {
  await fromTheFoot(page, 'How we sort search results');
  for (const name of [
    'Nobody pays to be first',
    'Best match',
    'Other orders',
    'What you typed',
    'Without a search',
    'Next to a product and your cart',
    'What does not change the order',
  ]) {
    await expect(page.getByRole('region', { name })).toBeVisible();
  }
  const rules = page.getByRole('region', { name: 'Best match' }).getByRole('listitem');
  await expect(rules).toHaveCount(5);
  await expect(rules.first()).toHaveText('What you can buy now comes first. Sold-out things come last, in every order.');
  await expect(rules.last()).toHaveText('Last, when two things are still equal: the one that came to the shop first.');
  // when the meaning of a search finds other things, closeness in meaning takes the fourth place
  await expect(page.getByRole('region', { name: 'Best match' })).toContainText(
    'the fourth rule is a different one',
  );
  // the other orders by the names the panel of a search gives them
  const others = page.getByRole('region', { name: 'Other orders' });
  await expect(others).toContainText('In “Filter and sort” you can choose another order.');
  await expect(others.getByRole('term')).toHaveText(['Lowest price', 'Fastest delivery', 'Country of origin']);
  // next to a product: the team's row first, which nobody pays for, then what people bought, then the department
  const rows = page.getByRole('region', { name: 'Next to a product and your cart' }).getByRole('listitem');
  await expect(rows).toHaveCount(4);
  await expect(rows.first()).toContainText('First, “Goes well with this” shows the things our team chose');
  await expect(rows.first()).toContainText('Nobody pays for a place in it.');
  await expect(rows.nth(1)).toContainText('“Often bought with this”');
  await expect(rows.nth(2)).toContainText('Last, a row shows more things from the same department');
  await expect(page.getByRole('region', { name: 'What does not change the order' })).toContainText(
    'for the same search, everybody gets the same order.',
  );
  await fine(page);

  // the page also comes whole from the server, before any script runs
  const made = await page.request.get('/how-we-sort');
  expect(made.status()).toBe(200);
  expect(await made.text()).toContain('Nobody can pay us to show a product first');
});

test('what a search finds links to how it is sorted', async ({ page, isMobile }) => {
  test.skip(isMobile, 'a phone has no room for it next to the count, so there it is at the foot of the page');
  await open(page, '/?q=bottle');
  await page.getByRole('link', { name: 'How we sort', exact: true }).click();
  await expect(heading(page)).toHaveText('How we sort search results');
});

test('a product says its own days to send it back', async ({ page }) => {
  await open(page, '/p/chai-mug-320-ml');
  await expect(
    page.getByText(/^(Can be sent back within \d+ days? of delivery\.|Cannot be sent back, unless it arrives damaged, wrong, or different from its photos\.)$/),
  ).toBeVisible();
});
