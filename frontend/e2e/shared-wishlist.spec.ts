import type { Browser, Page } from '@playwright/test';

import { bigEnoughToPress, expect, fitsTheScreen, heading, open, test, usableByEverybody } from './test';

const MUG = 'Chai mug, 320 ml';
const KURTA = 'Cotton kurta';
const TRAIN = 'Wooden toy train';

const shareButton = (page: Page) => page.getByRole('button', { name: 'Share this list' });
const sheet = (page: Page) => page.getByRole('dialog', { name: 'Share your wishlist' });
const nameBox = (page: Page) => sheet(page).getByRole('textbox', { name: 'A name for the list (if you like)' });
const linkBox = (page: Page) => sheet(page).getByRole('textbox', { name: 'The link' });
const makeLink = (page: Page) => sheet(page).getByRole('button', { name: 'Make a link' });
// the paragraph goes on after these words; a pattern is matched against its text with the spaces around it, so no "^"
const notShared = (page: Page) => sheet(page).getByText(/We make a link to your wishlist\./);
const shared = (page: Page) => sheet(page).getByText('Your wishlist is shared.');
const cartTab = (page: Page) => page.getByRole('link', { name: /^Cart(,|$)/ });
const heart = (page: Page, name: string) => page.getByRole('button', { name: `Save ${name} to your wishlist` });
/** A link of a shared list ends in 22 letters, digits, "-" and "_". */
const A_LINK = /\/list\/[\w-]{22}$/;

// a name with a phone number in it is refused by the server, and the sheet says so
test.use({ expected: /\b422\b/ });

// signing in, as in sign-in.spec.ts
const phoneBox = (page: Page) => page.getByRole('textbox', { name: 'Mobile number' });
const inbox = (page: Page) => page.getByRole('complementary', { name: 'Test inbox' });
const useCode = (page: Page) => inbox(page).getByRole('button', { name: 'Use this code' });
const newNumber = () => `9${String(Math.floor(Math.random() * 1e9)).padStart(9, '0')}`;
const shown = (number: string) => `+91 ${number.slice(0, 5)} ${number.slice(5)}`;

async function askForCode(page: Page, number: string): Promise<void> {
  await phoneBox(page).fill(number);
  await page.getByRole('button', { name: 'Send code' }).click();
  await expect(page.getByText(shown(number), { exact: true })).toBeVisible();
  await expect(useCode(page)).toBeVisible();
}

async function signIn(page: Page, number: string): Promise<void> {
  await open(page, '/account');
  await askForCode(page, number);
  await useCode(page).click();
  await expect(heading(page)).toHaveText('Your account');
}

/** The server has the change of the wishlist. */
const kept = (page: Page) =>
  page.waitForResponse((r) => r.url().includes('/api/shop/wishlist/') && r.request().method() === 'PUT' && r.ok());

/** Saves things with the hearts on the first page, and waits until the server has them. */
async function save(page: Page, ...names: string[]): Promise<void> {
  await open(page, '/');
  for (const name of names) {
    const done = kept(page);
    await heart(page, name).click();
    await done;
  }
}

/** Opens the wishlist and its sheet, and makes a link under the name given. The link, as the box shows it. */
async function share(page: Page, name = ''): Promise<string> {
  await open(page, '/wishlist');
  await shareButton(page).click();
  await expect(notShared(page)).toBeVisible();
  await nameBox(page).fill(name);
  await makeLink(page).click();
  await expect(shared(page)).toBeVisible();
  await expect(linkBox(page)).toHaveValue(A_LINK);
  return linkBox(page).inputValue();
}

/** The copying goes to a stand-in, to leave the clipboard of the computer alone; one that fails, if asked. */
async function standInClipboard(page: Page, fails = false): Promise<void> {
  await page.evaluate((fails) => {
    const copied: string[] = ((window as unknown as { copied: string[] }).copied = []);
    Object.defineProperty(navigator, 'clipboard', {
      configurable: true,
      value: {
        writeText: async (text: string) => {
          if (fails) throw new DOMException('Not allowed', 'NotAllowedError');
          copied.push(text);
        },
      },
    });
  }, fails);
}

const copied = (page: Page) => page.evaluate(() => (window as unknown as { copied: string[] }).copied);

/** A second shopper, in a browser of their own: not signed in, with a cart of their own. */
async function stranger(browser: Browser) {
  const context = await browser.newContext();
  return { page: await context.newPage(), close: () => context.close() };
}

test('the owner names the list and makes a link; whoever has it sees the things, never who made it', async ({
  page,
  browser,
}) => {
  const number = newNumber();
  await signIn(page, number);
  await save(page, KURTA, MUG);
  await open(page, '/wishlist');
  await shareButton(page).click();
  await expect(notShared(page)).toBeVisible();
  await usableByEverybody(page);
  await bigEnoughToPress(page);
  await fitsTheScreen(page);

  // everybody with the link sees the name, so a phone number stays out of it
  await nameBox(page).fill('Call 98000 00012');
  await makeLink(page).click();
  await expect(
    sheet(page).getByText('Please leave phone numbers out of the name: everybody with the link sees it.'),
  ).toBeVisible();
  await expect(nameBox(page)).toHaveAttribute('aria-invalid', 'true');
  await expect(nameBox(page)).toBeFocused();
  await expect(shared(page)).toHaveCount(0);

  await nameBox(page).fill('Diwali gifts');
  await makeLink(page).click();
  await expect(shared(page)).toBeVisible();
  await expect(linkBox(page)).toHaveValue(A_LINK);
  // the link is chosen, ready to be copied
  await expect(linkBox(page)).toBeFocused();
  await expect(nameBox(page)).toHaveValue('Diwali gifts');
  await expect(sheet(page).getByRole('button', { name: 'Save the name' })).toHaveCount(0);
  const link = await linkBox(page).inputValue();
  expect(new URL(link).origin).toBe(new URL(page.url()).origin);
  await usableByEverybody(page);
  await bigEnoughToPress(page);
  await fitsTheScreen(page);

  await standInClipboard(page);
  await sheet(page).getByRole('button', { name: 'Copy link' }).click();
  // the sheet shows the messages of the page too while it is open, so a message is looked for in it
  await expect(sheet(page).getByText('The link is copied. Paste it in a message to whoever you like.')).toBeVisible();
  expect(await copied(page)).toEqual([link]);
  await page.keyboard.press('Escape');
  await expect(sheet(page)).toBeHidden();

  const other = await stranger(browser);
  try {
    const answer = await other.page.goto(new URL(link).pathname, { waitUntil: 'networkidle' });
    expect(answer?.status()).toBe(200);
    // nothing of the owner, also not in what the server sent
    const sent = (await answer?.text()) ?? '';
    expect(sent).not.toContain(number);
    expect(sent).not.toContain(shown(number));
    await expect(other.page.locator('meta[name="robots"]')).toHaveAttribute('content', 'noindex');
    await expect(heading(other.page)).toHaveText('Diwali gifts');
    await expect(other.page.getByText("Somebody shared this list with you. The prices are today's.")).toBeVisible();
    const rows = other.page.getByRole('listitem');
    await expect(rows).toHaveCount(2);
    const kurta = rows.filter({ hasText: KURTA });
    const mug = rows.filter({ hasText: MUG });
    await expect(kurta).toContainText('from ₹899');
    await expect(mug).toContainText('₹249');
    await usableByEverybody(other.page);
    await bigEnoughToPress(other.page);
    await fitsTheScreen(other.page);

    // they put the things into a cart of their own
    await mug.getByRole('button', { name: 'Add to cart' }).click();
    await expect(other.page.getByText('Added to your cart.')).toBeVisible();
    await expect(mug).toContainText('In your cart.');
    await expect(mug.getByRole('button', { name: 'View cart' })).toBeVisible();
    await kurta.getByRole('button', { name: 'Choose size' }).click();
    const sizes = other.page.getByRole('dialog', { name: 'Choose a size' });
    await sizes.getByRole('button', { name: /^M\b/ }).click();
    await expect(sizes).toBeHidden();
    await expect(cartTab(other.page)).toHaveAccessibleName('Cart, 2 things');
  } finally {
    await other.close();
  }

  // the cart of the owner did not change, and the owner sees the list as the others see it
  await open(page, new URL(link).pathname);
  await expect(cartTab(page)).toHaveAccessibleName('Cart');
  await expect(heading(page)).toHaveText('Diwali gifts');
  await expect(page.getByText('This is your list as others see it, without your name or your number.')).toBeVisible();
  await page.getByRole('link', { name: 'Go to your wishlist' }).click();
  await expect(heading(page)).toHaveText('Wishlist');
});

test('the owner renames the list or stops sharing it; a stopped link shows nothing, also once shared again', async ({
  page,
  browser,
}) => {
  await signIn(page, newNumber());
  await save(page, TRAIN);
  const first = new URL(await share(page)).pathname;

  const other = await stranger(browser);
  try {
    await open(other.page, first);
    await expect(heading(other.page)).toHaveText('A wishlist');

    // a new name keeps the link
    await nameBox(page).fill('  Birthday   gifts ');
    await sheet(page).getByRole('button', { name: 'Save the name' }).click();
    await expect(sheet(page).getByText('The list is called "Birthday gifts" now.')).toBeVisible();
    await expect(nameBox(page)).toBeFocused();
    await expect(nameBox(page)).toHaveValue('Birthday gifts');
    await expect(sheet(page).getByRole('button', { name: 'Save the name' })).toHaveCount(0);
    expect(new URL(await linkBox(page).inputValue()).pathname).toBe(first);
    await other.page.reload({ waitUntil: 'networkidle' });
    await expect(heading(other.page)).toHaveText('Birthday gifts');

    // where copying does not work, the link is chosen, to be copied by hand
    await standInClipboard(page, true);
    await sheet(page).getByRole('button', { name: 'Copy link' }).click();
    await expect(sheet(page).getByText('Copying did not work here. The link is chosen: please copy it.')).toBeVisible();
    await expect(linkBox(page)).toBeFocused();

    // an empty list stays shared, and says so
    await page.keyboard.press('Escape');
    const done = kept(page);
    await page.getByRole('button', { name: `Take ${TRAIN} out of the wishlist` }).click();
    await expect(page.getByText(`${TRAIN} was taken out.`)).toBeVisible();
    await done;
    await other.page.reload({ waitUntil: 'networkidle' });
    await expect(other.page.getByText('There is nothing on this list right now.')).toBeVisible();
    await fitsTheScreen(other.page);

    // stopped, the link shows nothing any more
    await shareButton(page).click();
    await expect(shared(page)).toBeVisible();
    await sheet(page).getByRole('button', { name: 'Stop sharing' }).click();
    await expect(sheet(page)).toBeHidden();
    await expect(page.getByText('Stopped. The link shows nothing any more.')).toBeVisible();
    // the list is empty and not shared: there is nothing to share, and the focus went from the button to the heading
    await expect(shareButton(page)).toHaveCount(0);
    await expect(heading(page)).toBeFocused();
    const gone = await other.page.reload({ waitUntil: 'networkidle' });
    expect(gone?.status()).toBe(404);
    await expect(heading(other.page)).toHaveText('This list is not shared any more');
    await expect(other.page.locator('meta[name="robots"]')).toHaveAttribute('content', 'noindex');
    await usableByEverybody(other.page);

    // shared again, the list has a new link, and the old one stays dead
    await save(page, MUG);
    const second = new URL(await share(page)).pathname;
    expect(second).not.toBe(first);
    expect((await other.page.goto(first))?.status()).toBe(404);
    await open(other.page, second);
    await expect(heading(other.page)).toHaveText('A wishlist');
    await expect(other.page.getByRole('listitem').filter({ hasText: MUG })).toBeVisible();
  } finally {
    await other.close();
  }
});

test('a guest signs in to share, and comes back to the sheet', async ({ page }) => {
  await save(page, MUG);
  await open(page, '/wishlist');
  await shareButton(page).click();
  await expect(sheet(page).getByText(/A list is shared from an account\./)).toBeVisible();
  await expect(sheet(page).getByText('To sign in, we text you a code. There is no password.')).toBeVisible();
  await expect(nameBox(page)).toHaveCount(0);
  await usableByEverybody(page);
  await bigEnoughToPress(page);

  await sheet(page).getByRole('button', { name: 'Sign in with your phone' }).click();
  await expect(heading(page)).toHaveText('Sign in');
  await askForCode(page, newNumber());
  await useCode(page).click();
  await expect(page).toHaveURL(/\/wishlist$/);
  await expect(notShared(page)).toBeVisible();

  // Enter in the box makes the link
  await nameBox(page).fill('Wedding');
  await nameBox(page).press('Enter');
  await expect(shared(page)).toBeVisible();
  await expect(linkBox(page)).toHaveValue(A_LINK);
});

test.describe('a link that shows nothing', () => {
  test.use({ expected: /404/ });

  test('a link with a mistake in it answers with 404, and a way on', async ({ page }) => {
    const answer = await page.goto('/list/abcdefghijklmnopqrstuv');
    expect(answer?.status()).toBe(404);
    await expect(heading(page)).toHaveText('This list is not shared any more');
    await expect(page.locator('meta[name="robots"]')).toHaveAttribute('content', 'noindex');
    await page.getByRole('link', { name: 'Go to the shop' }).click();
    await expect(page).toHaveURL(/\/$/);
  });
});
