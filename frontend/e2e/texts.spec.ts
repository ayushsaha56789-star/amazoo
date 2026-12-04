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

const TEXTS = `${ADMIN}/api/admin/shop-details/texts`;
/** On a laptop no text and no email leaves: each only shows in the test inbox. */
const NONE_LEAVE = 'None leave: each only shows in the test inbox';

/** The bar at the bottom that says what just happened. */
const bar = (page: Page) => page.locator('ui-message-bar');
const saveButton = (page: Page) => page.getByRole('button', { name: 'Save the IDs' });
const register = (page: Page) => page.getByRole('region', { name: 'Registering the texts' });

/** What the panel of sending says next to a name, such as "Texts". */
const fact = (page: Page, name: string) =>
  page
    .getByRole('region', { name: 'How sending goes' })
    .locator('.facts > div')
    .filter({ has: page.locator('dt', { hasText: new RegExp(`^${name}$`) }) })
    .locator('dd');

interface Registration {
  header: string;
  entity: string;
  texts: { key: string; templateId: string }[];
}

/** Only what the owner writes on the page: the sender ID, the ID of the business and the template IDs. */
const ids = (r: Registration) => ({
  header: r.header,
  entity: r.entity,
  templateIds: Object.fromEntries(r.texts.map((t) => [t.key, t.templateId])),
});

/** The admin API as the person signed in on this page: the key against forged requests comes from its cookie. */
async function ask(page: Page, method: 'GET' | 'PUT', data?: unknown): Promise<Registration> {
  const key = (await page.context().cookies(ADMIN)).find((c) => c.name === 'XSRF-TOKEN')?.value ?? '';
  const answer = await page.request.fetch(TEXTS, { method, headers: { 'x-xsrf-token': decodeURIComponent(key) }, data });
  expect(answer.ok(), await answer.text()).toBe(true);
  return (await answer.json()) as Registration;
}

test.describe('the texts and emails of the shop', () => {
  // IDs that are not right are refused
  test.use({ expected: /\b422\b/ });

  test('show the owner how sending goes, and the words to register each text with', async ({ page }) => {
    await asSampleOwner(page);
    await open(page, `${ADMIN}/texts`);
    await expect(heading(page)).toHaveText('Texts and emails');
    await expect(page).toHaveTitle('Texts and emails · Admin');
    await expect(page.getByText('Asking the server.')).toHaveCount(0);
    const menu = page.getByRole('navigation', { name: 'Main' });
    await expect(menu.getByRole('link', { name: 'Texts and emails' })).toBeVisible();

    await expect(fact(page, 'Texts')).toHaveText(NONE_LEAVE);
    await expect(fact(page, 'Emails')).toHaveText(NONE_LEAVE);
    await expect(fact(page, 'Waiting now')).toHaveText(/^\d+$/);
    await expect(fact(page, 'Not sent in the last 24 hours')).toHaveText(/^\d+$/);

    // every text the shop sends, and nothing else is asked: the keys of the services are only set on the server
    const texts = register(page).getByRole('group');
    const count = await texts.count();
    expect(count, 'the texts of the shop').toBeGreaterThan(10);
    await expect(register(page).getByRole('textbox')).toHaveCount(count + 2);
    await expect(register(page).getByRole('textbox', { name: 'Template ID' })).toHaveCount(count);

    const signIn = register(page).getByRole('group', { name: 'Sign-in code' });
    await expect(signIn).toContainText('Kind of template: Service Implicit');
    const words = signIn.locator('.words');
    await expect(words).toHaveText(
      /^\{#var#\} is your \S.* sign-in code\. It works for 10 minutes\. Nobody from \S.* will ever ask you for it\.$/,
    );
    await expect(signIn.getByText(/^A shopper gets, for example: 123456 is your \S.* sign-in code\./)).toBeVisible();
    // the one text a shopper asks for is of the other kind
    await expect(register(page).getByRole('group', { name: 'Back in stock' })).toContainText(
      'Kind of template: Service Explicit',
    );

    // the words go on the clipboard as shown; here a stand-in for it, to leave the one of the computer alone
    await page.evaluate(() => {
      const copied: string[] = ((window as unknown as { copied: string[] }).copied = []);
      Object.defineProperty(navigator, 'clipboard', {
        configurable: true,
        value: { writeText: async (text: string) => void copied.push(text) },
      });
    });
    await signIn.getByRole('button', { name: 'Copy the words of Sign-in code' }).click();
    await expect(bar(page)).toContainText('The words of "Sign-in code" are copied.');
    const copied = await page.evaluate(() => (window as unknown as { copied: string[] }).copied);
    expect(copied).toEqual([await words.textContent()]);
    await fine(page);
  });

  test('refuse IDs that are not the ones of a DLT platform, and keep none of them', async ({ page }) => {
    await asSampleOwner(page);
    await open(page, `${ADMIN}/texts`);
    await expect(heading(page)).toHaveText('Texts and emails');
    const before = ids(await ask(page, 'GET'));
    const header = page.getByLabel('Sender ID');
    const entity = page.getByLabel('ID of the business');
    try {
      await header.fill('AZ');
      await saveButton(page).click();
      await expect(header).toBeFocused();
      await expect(header).toHaveAccessibleDescription(
        /A sender ID has 3 to 11 capital letters or digits, most often 6 letters, such as AMAZOO\./,
      );
      await fine(page);

      await header.fill(before.header);
      await entity.fill('12345');
      await saveButton(page).click();
      await expect(entity).toBeFocused();
      await expect(entity).toHaveAccessibleDescription(
        /The ID of the business on the DLT platform has only digits, most often 19\. Please copy it again/,
      );

      // each text has an ID of its own; the spaces of a copied one are taken out
      await entity.fill(before.entity);
      const template = register(page).getByRole('textbox', { name: 'Template ID' });
      await template.nth(0).fill('1207 1000 0000 0000 001');
      await template.nth(1).fill('1207100000000000001');
      await saveButton(page).click();
      await expect(template.nth(1)).toBeFocused();
      await expect(template.nth(1)).toHaveAccessibleDescription(/^This is the template ID of ".+" too: each text has its own\./);

      // nothing was kept
      expect(ids(await ask(page, 'GET'))).toEqual(before);
      await page.reload();
      await expect(page.getByLabel('Sender ID')).toHaveValue(before.header);
    } finally {
      // as it was, also when the test stopped on the way; a trouble here must not hide the first one
      await (async () => {
        if (JSON.stringify(ids(await ask(page, 'GET'))) !== JSON.stringify(before)) await ask(page, 'PUT', before);
      })().catch((e: unknown) => console.error('The IDs of the texts were not put back:', e));
    }
  });
});
