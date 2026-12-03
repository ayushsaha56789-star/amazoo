import type { Page } from '@playwright/test';

import {
  bigEnoughToPress,
  expect,
  fitsTheScreen,
  heading,
  open,
  test,
  usableByEverybody,
  wideLetters,
} from './test';

const MUG = 'Chai mug, 320 ml';
const KURTA = 'Cotton kurta';

/** Signing in is at the top of every page. Once the browser is signed in it says "Account". */
const me = (page: Page) => page.getByRole('link', { name: /^(Sign in|Account)$/ });
const cartTab = (page: Page) => page.getByRole('link', { name: /^Cart(,|$)/ });
const wishlistTab = (page: Page) => page.getByRole('link', { name: /^Wishlist(,|$)/ });
const phoneBox = (page: Page) => page.getByRole('textbox', { name: 'Mobile number' });
const codeBox = (page: Page) => page.getByRole('textbox', { name: 'The code from the text' });
/** Until the shop really sends texts, the sign-in page shows them here. */
const inbox = (page: Page) => page.getByRole('complementary', { name: 'Test inbox' });
const useCode = (page: Page) => inbox(page).getByRole('button', { name: 'Use this code' });

const DEVANAGARI = '०१२३४५६७८९';
const inDevanagari = (digits: string) => [...digits].map((d) => DEVANAGARI[Number(d)]).join('');

/** A number of its own for every test, so that the waits between the codes of one number do not meet. */
const newNumber = () => `9${String(Math.floor(Math.random() * 1e9)).padStart(9, '0')}`;
/** A number as the shop shows it. */
const shown = (number: string) => `+91 ${number.slice(0, 5)} ${number.slice(5)}`;

/** The server has the change of the list. */
const changed = (page: Page, list: 'cart' | 'wishlist') =>
  page.waitForResponse(
    (r) => r.url().includes(`/api/shop/${list}/`) && r.request().method() === 'PUT' && r.ok(),
  );

/** A guest puts the mug in the cart and the kurta in the wishlist. */
async function pickTwo(page: Page): Promise<void> {
  await open(page, '/');
  let done = changed(page, 'cart');
  await page.getByRole('button', { name: `Add ${MUG} to the cart` }).click();
  await done;
  done = changed(page, 'wishlist');
  await page.getByRole('button', { name: `Save ${KURTA} to your wishlist` }).click();
  await done;
}

/** Asks for a code on the sign-in page, and waits until the test inbox shows the text. */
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

/** The code in the newest text of the test inbox. */
async function codeInInbox(page: Page): Promise<string> {
  const text = await inbox(page)
    .getByText(/ is your .+ sign-in code\./)
    .textContent();
  return /\b\d{6}\b/.exec(text ?? '')?.[0] ?? '';
}

test('what a guest picked joins the account and waits there', async ({ page }) => {
  const number = newNumber();
  await pickTwo(page);
  await expect(me(page)).toHaveAccessibleName('Sign in');

  await me(page).click();
  await expect(heading(page)).toHaveText('Sign in');
  await expect(page).toHaveTitle(/^Sign in - /);
  await expect(me(page)).toHaveAttribute('aria-current', 'page');
  await askForCode(page, number);
  await expect(codeBox(page)).toBeFocused();

  // a new code can be asked for after a while, which counts down
  const wait = page.getByText(/^You can ask for a new code in \d+ seconds\.$/);
  const before = await wait.textContent();
  await expect(wait).not.toHaveText(before ?? '');

  // the phone offers the code from the text by itself; here the test inbox does
  await expect(
    inbox(page).getByText(/^\d{6} is your .+ sign-in code\. It works for 10 minutes\./),
  ).toBeVisible();
  await useCode(page).click();
  await expect(
    page.getByText('You are signed in. The 2 things you picked are in your account now.'),
  ).toBeVisible();
  // back to where the shopping was, with the same things
  await expect(page).toHaveURL(/^http:\/\/[^/]+\/$/);
  await expect(me(page)).toHaveAccessibleName('Account');
  await expect(cartTab(page)).toHaveAccessibleName('Cart, 1 thing');
  await expect(wishlistTab(page)).toHaveAccessibleName('Wishlist, 1 thing');

  // the browser stays signed in
  await page.reload();
  await expect(me(page)).toHaveAccessibleName('Account');
  await expect(cartTab(page)).toHaveAccessibleName('Cart, 1 thing');

  // the account shows its number; signing out leaves the browser empty
  await me(page).click();
  await expect(heading(page)).toHaveText('Your account');
  await expect(page).toHaveTitle(/^Your account - /);
  await expect(page.getByText(shown(number), { exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Sign out', exact: true }).click();
  await expect(
    page.getByText('You are signed out. Your cart and wishlist wait in your account.'),
  ).toBeVisible();
  await expect(heading(page)).toHaveText('Sign in');
  await expect(page).toHaveTitle(/^Sign in - /);
  await expect(me(page)).toHaveAccessibleName('Sign in');
  await expect(cartTab(page)).toHaveAccessibleName('Cart');
  await expect(wishlistTab(page)).toHaveAccessibleName('Wishlist');

  // signing in again brings them back
  await askForCode(page, number);
  await useCode(page).click();
  await expect(page.getByText('You are signed in.', { exact: true })).toBeVisible();
  await expect(me(page)).toHaveAccessibleName('Account');
  await expect(cartTab(page)).toHaveAccessibleName('Cart, 1 thing');
  await expect(wishlistTab(page)).toHaveAccessibleName('Wishlist, 1 thing');
});

test('the other tabs of the browser sign in and out with it', async ({ page, context }) => {
  const other = await context.newPage();
  await open(other, '/');
  const done = changed(other, 'cart');
  await other.getByRole('button', { name: `Add ${MUG} to the cart` }).click();
  await done;

  await signIn(page, newNumber());
  await expect(me(other)).toHaveAccessibleName('Account');
  await expect(cartTab(other)).toHaveAccessibleName('Cart, 1 thing');

  await page.getByRole('button', { name: 'Sign out', exact: true }).click();
  await expect(me(other)).toHaveAccessibleName('Sign in');
  await expect(cartTab(other)).toHaveAccessibleName('Cart');
});

test('signing out on all devices signs out the other browsers too', async ({ page, browser }) => {
  const number = newNumber();
  const otherBrowser = await browser.newContext();
  const other = await otherBrowser.newPage();
  await signIn(other, number);
  await signIn(page, number);

  await page.getByRole('button', { name: 'Sign out on all your devices' }).click();
  await expect(page.getByText('You are signed out on all your devices.')).toBeVisible();
  await expect(me(page)).toHaveAccessibleName('Sign in');

  await other.reload();
  await expect(heading(other)).toHaveText('Sign in');
  await expect(me(other)).toHaveAccessibleName('Sign in');
  await otherBrowser.close();
});

test.describe('mistakes', () => {
  // the browser tells of every answer that is a no
  test.use({ expected: /status of 422/ });

  test('a wrong number or code is explained beside its box', async ({ page }) => {
    await open(page, '/account');
    await phoneBox(page).fill('12345');
    await page.getByRole('button', { name: 'Send code' }).click();
    await expect(
      page.getByText('Type a 10-digit mobile number, such as 98765 43210.'),
    ).toBeVisible();
    await expect(phoneBox(page)).toHaveAttribute('aria-invalid', 'true');
    await expect(phoneBox(page)).toBeFocused();

    // a number as people type it, also in Devanagari digits
    const number = newNumber();
    await phoneBox(page).fill(
      `+91 ${inDevanagari(number.slice(0, 5))} ${inDevanagari(number.slice(5))}`,
    );
    await page.getByRole('button', { name: 'Send code' }).click();
    await expect(page.getByText(shown(number), { exact: true })).toBeVisible();
    await expect(codeBox(page)).not.toHaveAttribute('aria-invalid');
    const code = await codeInInbox(page);
    expect(code).toMatch(/^\d{6}$/);

    // six digits are tried as soon as they are typed
    await codeBox(page).pressSequentially(code === '000000' ? '111111' : '000000');
    await expect(page.getByText('That code is not right. 4 tries left.')).toBeVisible();
    await expect(codeBox(page)).toHaveAttribute('aria-invalid', 'true');
    await expect(codeBox(page)).toBeFocused();

    await codeBox(page).fill('123');
    await page.getByRole('button', { name: 'Sign in', exact: true }).click();
    await expect(page.getByText('The code has 6 digits.')).toBeVisible();

    // back to the number and on again: the code that was sent still works, so no new one is asked for
    await page.getByRole('button', { name: 'Change number' }).click();
    await expect(phoneBox(page)).toBeFocused();
    await page.getByRole('button', { name: 'Send code' }).click();
    await expect(codeBox(page)).toBeFocused();
    expect(await codeInInbox(page)).toBe(code);

    // the right code, also in Devanagari digits
    await codeBox(page).fill(inDevanagari(code));
    await expect(page.getByText('You are signed in.', { exact: true })).toBeVisible();
    // a page that was opened by itself stays, and shows the account
    await expect(heading(page)).toHaveText('Your account');
    await expect(heading(page)).toBeFocused();
    await expect(page.getByText(shown(number), { exact: true })).toBeVisible();
  });
});

/** The widths of the other tests that everything fits, with the edges of every layout. */
const WIDTHS = [320, 360, 414, 600, 640, 641, 768, 820, 821, 1000, 1001, 1100, 1101, 1280, 1920];

/** Each step of signing in, on the screen of the test: the number, a wrong number, the code, and the account. */
async function eachStep(page: Page, check: () => Promise<void>): Promise<void> {
  await open(page, '/account');
  await expect(heading(page)).toHaveText('Sign in');
  await check();

  await phoneBox(page).fill('12345');
  await page.getByRole('button', { name: 'Send code' }).click();
  await expect(page.getByText('Type a 10-digit mobile number, such as 98765 43210.')).toBeVisible();
  await check();

  await askForCode(page, newNumber());
  await check();

  await useCode(page).click();
  await expect(heading(page)).toHaveText('Your account');
  await check();
}

test.describe('every step', () => {
  // the wrong number is a no from the server, which the browser tells of
  test.use({ expected: /status of 422/ });

  for (const scheme of ['light', 'dark'] as const) {
    test.describe(scheme, () => {
      test.use({ colorScheme: scheme });

      test('signing in can be used by everybody', async ({ page }) => {
        await eachStep(page, async () => {
          await usableByEverybody(page);
          await bigEnoughToPress(page);
          await fitsTheScreen(page);
        });
      });
    });
  }

  for (const wide of [false, true]) {
    const letters = wide ? 'much wider letters' : 'its own letters';
    test(`signing in fits every screen with ${letters}`, async ({ page, isMobile }) => {
      test.skip(isMobile, 'the widths are set here');
      // the most there is at the top: the counts of the cart and the wishlist too
      await pickTwo(page);
      await eachStep(page, async () => {
        if (wide) await wideLetters(page);
        for (const width of WIDTHS) {
          await page.setViewportSize({ width, height: 800 });
          await fitsTheScreen(page);
        }
        await page.setViewportSize({ width: 1280, height: 800 });
      });
    });
  }
});
