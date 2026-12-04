import type { Page } from '@playwright/test';

import { ADMIN, asSampleOwner } from './admin';
import { bigEnoughToPress, expect, fitsTheScreen, heading, open, test, usableByEverybody } from './test';

/** Usable with a screen reader and by touch, and nothing sticks out of a small screen. */
async function fine(page: Page): Promise<void> {
  // the menu stays at the top of a big screen, and a button half under it would be measured as too small
  await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }));
  await usableByEverybody(page);
  await bigEnoughToPress(page);
  await fitsTheScreen(page);
}

const CARE = `${ADMIN}/api/admin/shop-details/help`;

/** The admin API as the person signed in on this page: the key against forged requests comes from its cookie. */
async function ask(page: Page, method: 'GET' | 'PUT', url: string, data?: unknown): Promise<unknown> {
  const key = (await page.context().cookies(ADMIN)).find((c) => c.name === 'XSRF-TOKEN')?.value ?? '';
  const answer = await page.request.fetch(url, { method, headers: { 'x-xsrf-token': decodeURIComponent(key) }, data });
  expect(answer.ok(), await answer.text()).toBe(true);
  return answer.json();
}

test('the help page answers first, then says how to reach a person and who sells', async ({ page }) => {
  await open(page, '/');
  await page.getByRole('contentinfo').getByRole('link', { name: 'Help and contact' }).click();
  await expect(heading(page)).toHaveText('Help and contact');
  await expect(page).toHaveTitle(/^Help and contact - /);

  // the answers open one by one, with the rules of this shop in them
  const answers = page.getByRole('region', { name: 'Answers' });
  await expect(answers.locator('summary')).toHaveText([
    'When does my order arrive?',
    'How do I pay?',
    'What does delivery cost?',
    'Can I cancel an order?',
    'How do I send something back?',
    'When do I get my money back?',
    'Can I change the size or colour?',
  ]);
  const cost = answers.getByText(/^₹[\d,.]+ for an order, and nothing when its items come to ₹[\d,.]+ or more\.$/);
  await expect(cost).toBeHidden();
  await answers.getByText('What does delivery cost?').click();
  await expect(cost).toBeVisible();
  await answers.getByText('How do I pay?').click();
  await expect(answers.getByText(/Cash on delivery is for orders up to ₹[\d,]+\./)).toBeVisible();
  await answers.getByText('Can I cancel an order?').click();
  await expect(answers.getByText('Yes, until it leaves us', { exact: false })).toBeVisible();
  await fine(page);

  // a person, complaints and who sells follow: as the owner wrote them, or said to come before the shop opens
  for (const name of ['Talk to a person', 'Complaints', 'About the shop']) {
    await expect(page.getByRole('region', { name })).toBeVisible();
  }
  const complaints = page.getByRole('region', { name: 'Complaints' });
  await expect(complaints).toContainText('A person answers within 48 hours, and we resolve it within one month.');
  await expect(complaints).toContainText('and email you a copy if your account has an email address.');
  await expect(complaints.getByRole('link', { name: 'Make a complaint' })).toHaveAttribute('href', '/complaints/new');
  await expect(complaints.getByRole('link', { name: 'Your complaints' })).toHaveAttribute('href', '/complaints');
  await expect(page.getByRole('region', { name: 'About the shop' }).getByText('Sold by')).toBeVisible();

  // the page also comes whole from the server, before any script runs
  const made = await page.request.get('/help');
  expect(made.status()).toBe(200);
  expect(await made.text()).toContain('A person answers within 48 hours');
});

test.describe('customer care and the grievance officer', () => {
  // a grievance officer without a designation is refused
  test.use({ expected: /\b422\b/ });

  test('show on the help page as the owner writes them', async ({ page }, info) => {
    // one for the whole shop, and both screens run at once: the laptop changes it
    test.skip(info.project.use.isMobile === true, 'the laptop changes how shoppers reach a person');
    await asSampleOwner(page);
    await open(page, `${ADMIN}/shop`);
    await expect(heading(page)).toHaveText('Shop details');
    const before = await ask(page, 'GET', CARE);
    try {
      await page.getByLabel('Customer care phone').fill(' 1800 123  4567 ');
      await page.getByLabel('Customer care email').fill('Help@Amazoo.Example');
      await page.getByLabel('Hours').fill('Every day, 9 am to 9 pm');
      await page.getByLabel('Grievance officer').fill('Asha Rao');
      await page.getByLabel('Their designation').fill('');
      await page.getByLabel('Their phone').fill('');
      await page.getByLabel('Their email').fill('asha@amazoo.example');
      const save = page.getByRole('button', { name: 'Save how shoppers reach a person' });

      // the rules ask to show what the officer is in the shop
      await save.click();
      const wrong = page.getByText('The rules ask to show what the grievance officer is in the shop.', { exact: false });
      await expect(wrong).toBeVisible();
      await expect(page.getByLabel('Their designation')).toBeFocused();
      await fine(page);

      await page.getByLabel('Their designation').fill('Customer care manager');
      await save.click();
      await expect(page.locator('ui-message-bar')).toContainText('How shoppers reach a person is saved.');
      await expect(page.getByLabel('Customer care phone')).toHaveValue('1800 123 4567');
      await expect(page.getByLabel('Customer care email')).toHaveValue('help@amazoo.example');

      await open(page, '/help');
      const person = page.getByRole('region', { name: 'Talk to a person' });
      const phone = person.getByRole('link', { name: '1800 123 4567' });
      await expect(phone).toHaveAttribute('href', 'tel:18001234567');
      const email = person.getByRole('link', { name: 'help@amazoo.example' });
      await expect(email).toHaveAttribute('href', 'mailto:help@amazoo.example');
      await expect(person).toContainText('Every day, 9 am to 9 pm');
      const complaints = page.getByRole('region', { name: 'Complaints' });
      await expect(complaints).toContainText('Asha Rao, Customer care manager');
      await expect(complaints.getByRole('link', { name: 'asha@amazoo.example' })).toBeVisible();
      await fine(page);
    } finally {
      // what was there before, also when the test stopped on the way; a trouble here must not hide the first one
      await ask(page, 'PUT', CARE, before).catch((e: unknown) => console.error('The help details were not put back:', e));
    }
  });
});
