import type { Page } from '@playwright/test';

import { ADMIN, asSampleOwner, codeFor } from './admin';
import { bigEnoughToPress, expect, fitsTheScreen, heading, open, test, usableByEverybody } from './test';

/** Usable with a screen reader and by touch, and nothing sticks out of a small screen. */
async function fine(page: Page): Promise<void> {
  // On a big screen the menu stays at the top while the page moves under it. A button that has slid under
  // the menu's links would be measured as too small to press, so every check starts at the top of the page.
  await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }));
  await usableByEverybody(page);
  await bigEnoughToPress(page);
  await fitsTheScreen(page);
}

test.describe('somebody new', () => {
  // a missing answer on purpose, and a link that is used up, are answered with 422 and 404
  test.use({ expected: /\b(404|422)\b/ });

  test('is invited by an owner, joins, signs in with a spare code and is switched off again', async ({ page }, info) => {
    test.slow();
    const unique = `${Date.now().toString(36)}-${info.project.name}`;
    const name = `Test person ${unique}`;
    const email = `test-${unique}@example.com`;
    const password = 'quiet river lantern morning';

    // the owner makes a link; a missing answer is pointed out first
    await asSampleOwner(page);
    await open(page, `${ADMIN}/staff`);
    await expect(heading(page)).toHaveText('Staff');
    await page.getByRole('button', { name: 'Add somebody' }).click();
    await page.getByLabel('Name', { exact: true }).fill(name);
    await page.getByLabel('E-mail address', { exact: true }).fill(email);
    await page.getByRole('button', { name: 'Make the link' }).click();
    await expect(page.getByText('Please choose what this person works on.')).toBeVisible();
    await fine(page);
    await page.getByRole('checkbox', { name: /^Products and stock/ }).check();
    await page.getByRole('button', { name: 'Make the link' }).click();
    const address = page.locator('.address');
    await expect(address).toHaveText(new RegExp(String.raw`^${ADMIN}/invitation#\S+$`));
    const link = (await address.textContent())?.trim() ?? '';
    await fine(page);
    const people = (await (await page.request.get(`${ADMIN}/api/admin/staff`)).json()) as {
      people: { id: number; email: string }[];
    };
    const id = people.people.find((p) => p.email === email)?.id;
    expect(id).toBeDefined();

    // the new person opens the link: a password, then the app for the codes, then the spare codes
    await page.context().clearCookies();
    await open(page, link);
    await expect(heading(page)).toHaveText(`Welcome, ${name}`);
    await fine(page);
    await page.getByLabel('Choose a password').fill(password);
    await page.getByRole('button', { name: 'Save the password' }).click();
    await expect(heading(page)).toHaveText('Set up the app for the codes');
    const letters = page.locator('.letters');
    await expect(letters).not.toBeEmpty();
    await fine(page);
    await page.getByLabel('The 6 digits that the app shows now').fill(codeFor((await letters.textContent()) ?? ''));
    await page.getByRole('button', { name: 'Check' }).click();
    await expect(heading(page)).toHaveText('Keep your spare codes');
    const spares = await page.getByRole('list', { name: 'Spare codes' }).getByRole('listitem').allTextContents();
    expect(spares.length).toBeGreaterThan(1);
    await fine(page);
    await page.getByRole('button', { name: 'Done, I kept them' }).click();
    await expect(heading(page)).toHaveText('Overview');
    await expect(page.getByText(`Hello ${name}.`)).toBeVisible();
    // only owners see the staff, the log, and the texts with their IDs
    const menu = page.getByRole('navigation', { name: 'Main' });
    await expect(menu.getByRole('link', { name: 'Overview' })).toBeVisible();
    await expect(menu.getByRole('link', { name: 'Staff' })).toHaveCount(0);
    await expect(menu.getByRole('link', { name: 'Texts and emails' })).toHaveCount(0);

    // they sign out; the link works only once; signing in takes the password and a spare code
    await page.getByRole('link', { name: `Your account: ${name}` }).click();
    await expect(heading(page)).toHaveText('Your account');
    await fine(page);
    await page.getByRole('button', { name: 'Sign out' }).click();
    await expect(heading(page)).toHaveText('Sign in');
    await open(page, link);
    await expect(heading(page)).toHaveText('This link does not work any more');
    await fine(page);
    await page.getByRole('link', { name: 'Sign in' }).click();
    await page.getByLabel('E-mail address', { exact: true }).fill(email);
    await page.getByLabel('Password', { exact: true }).fill(password);
    await page.getByRole('button', { name: 'Next' }).click();
    await expect(heading(page)).toHaveText('The code from your phone');
    await page.getByRole('button', { name: 'Use a spare code instead' }).click();
    await page.getByLabel('A spare code').fill(spares[0].trim());
    await fine(page);
    await page.getByRole('button', { name: 'Sign in' }).click();
    await expect(heading(page)).toHaveText('Overview');

    // the owner sees them, switches them off, takes it back, and switches them off for good
    await page.context().clearCookies();
    await asSampleOwner(page);
    await open(page, `${ADMIN}/staff`);
    const card = page.locator('admin-person').filter({ hasText: email });
    await expect(card).toContainText('Last signed in');
    await card.getByRole('button', { name: 'Switch off' }).click();
    await expect(page.getByText(`${name} is switched off.`)).toBeVisible();
    await fine(page);
    await page.getByRole('button', { name: 'Undo' }).click();
    await expect(page.getByText(`${name} can sign in again.`)).toBeVisible();
    await card.getByRole('button', { name: 'Switch off' }).click();
    await expect(page.getByText(`${name} is switched off.`)).toBeVisible();
    await page.getByText(/^Switched off: \d+$/).click();
    await expect(card).toContainText('Switched off: cannot sign in.');

    // the log keeps every step: all that happened to the account, and what the person did
    await open(page, `${ADMIN}/log?subject=staff&id=${id}`);
    await expect(page.getByText('Only the changes of one staff account.')).toBeVisible();
    for (const said of [
      `Invited ${name} (${email}) to work on: Products and stock.`,
      'Chose a password and joined the shop.',
      'Set up the app for the codes.',
      `Switched the account of ${name} on again.`,
    ]) {
      await expect(page.getByText(said)).toBeVisible();
    }
    await expect(page.getByText(/^Signed in with a spare code\./)).toBeVisible();
    await expect(page.getByText(`Switched off the account of ${name}.`, { exact: false })).toHaveCount(2);
    await fine(page);
    await page.getByLabel('Whose changes').selectOption({ label: name });
    await expect(page.getByText('Chose a password and joined the shop.')).toBeVisible();
    await expect(page.getByText(/^Invited /)).toHaveCount(0);
  });
});

const signedIn = {
  'the overview': '/',
  'the staff': '/staff',
  'the log': '/log',
  'the shop details': '/shop',
  'the texts and emails': '/texts',
  'the cash': '/cash',
  'your account': '/account',
};

for (const scheme of ['light', 'dark'] as const) {
  test.describe(scheme, () => {
    test.use({ colorScheme: scheme });

    for (const [name, path] of Object.entries(signedIn)) {
      test(`${name} on the admin website can be used by everybody`, async ({ page }) => {
        await asSampleOwner(page);
        await open(page, `${ADMIN}${path}`);
        await expect(heading(page)).toBeVisible();
        await expect(page.getByText('Asking the server.')).toHaveCount(0);
        await fine(page);
      });
    }
  });
}
