import type { Page } from '@playwright/test';

import {
  bigEnoughToPress,
  expect,
  fitsTheScreen,
  heading,
  open,
  stillness,
  test,
  usableByEverybody,
  wideLetters,
} from './test';

const KURTA = 'Cotton kurta';
/** Size XL of the sample kurta is sold out in every colour, and Yellow is the colour it opens with. */
const KURTA_XL = '/p/cotton-kurta?colour=Yellow&size=XL';
const THING = 'Cotton kurta, Yellow, size XL';

/** The words a shopper agrees to, which the server keeps with the alert. */
const words = (number: string) =>
  `We will send one text to the number ending ${number.slice(-2)} when ${THING}, can be bought again. ` +
  'Nothing else will be sent.';

const sheet = (page: Page) => page.getByRole('dialog', { name: 'Tell me when it is back' });
const tellMe = (page: Page) => page.getByRole('button', { name: 'Tell me when it is back' });
const waits = (page: Page) => page.getByText('We will tell you once', { exact: true });
/** The texts asked for, on the account page. */
const texts = (page: Page) => page.getByRole('region', { name: 'Texts you asked for' });

// signing in, as in sign-in.spec.ts
const me = (page: Page) => page.getByRole('link', { name: /^(Sign in|Account)$/ });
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

test('a guest signs in for it, agrees to the words, and can stop it in the account', async ({ page }) => {
  const number = newNumber();
  await open(page, '/p/cotton-kurta');

  // a size that is sold out can be chosen, and offers a text in place of "Add to cart"
  const xl = page.getByRole('button', { name: 'XL, sold out' });
  await xl.click();
  await expect(xl).toHaveAttribute('aria-pressed', 'true');
  await expect(page.getByText('Size XL is sold out.')).toBeVisible();
  await tellMe(page).click();

  // the text goes to the phone of the account, so a guest signs in first
  await expect(sheet(page).getByText(THING, { exact: true })).toBeVisible();
  await sheet(page).getByRole('button', { name: 'Sign in with your phone' }).click();
  await expect(heading(page)).toHaveText('Sign in');
  await askForCode(page, number);
  await useCode(page).click();

  // back on the kurta, the sheet comes again, now with the very words to agree to
  await expect(page).toHaveURL(/\/p\/cotton-kurta\?colour=Yellow&size=XL$/);
  await expect(sheet(page).getByText(words(number), { exact: true })).toBeVisible();
  await sheet(page).getByRole('button', { name: 'Yes, text me once' }).click();
  await expect(sheet(page)).toBeHidden();
  await expect(page.getByText('We will text you once when it is back.')).toBeVisible();
  await expect(waits(page)).toBeVisible();
  await expect(tellMe(page)).toHaveCount(0);

  // the account lists it, and it can be stopped there
  await me(page).click();
  await expect(heading(page)).toHaveText('Your account');
  // the comma that only a screen reader says comes with a space before it in the name, as in the wishlist
  await expect(texts(page).getByRole('link', { name: /^Cotton kurta ?, ?Yellow, size XL$/ })).toBeVisible();
  await texts(page).getByRole('button', { name: 'Stop' }).click();
  await expect(page.getByText('Stopped. No text will come for it.')).toBeVisible();
  await expect(texts(page)).toHaveCount(0);

  // and the kurta offers it again
  await page.goBack();
  await expect(tellMe(page)).toBeVisible();
  await expect(waits(page)).toHaveCount(0);
});

test('the size sheet and the wishlist offer it too, and it can be undone', async ({ page }) => {
  const number = newNumber();
  await signIn(page, number);

  // a size that is sold out, in the sheet that asks for the size first
  await open(page, '/');
  await page.getByRole('button', { name: `Add ${KURTA} to the cart` }).click();
  const sizes = page.getByRole('dialog', { name: 'Choose a size' });
  await sizes.getByRole('button', { name: /^XL\b/ }).press('Enter');
  await expect(sizes.getByText('Size XL is sold out.')).toBeVisible();
  await sizes.getByRole('button', { name: 'Tell me when it is back' }).click();
  await expect(sizes).toBeHidden();
  await expect(sheet(page).getByText(words(number), { exact: true })).toBeVisible();
  await sheet(page).getByRole('button', { name: 'No, thank you' }).click();
  await expect(sheet(page)).toBeHidden();

  // a wish for that size has it in its row
  await open(page, KURTA_XL);
  const saved = page.waitForResponse(
    (r) => r.url().includes('/api/shop/wishlist/') && r.request().method() === 'PUT' && r.ok(),
  );
  await page.getByRole('button', { name: 'Add to wishlist', exact: true }).click();
  await saved;
  await open(page, '/wishlist');
  const row = page.getByRole('listitem').filter({ hasText: KURTA });
  await expect(row.getByText('Size XL is sold out.')).toBeVisible();
  await row.getByRole('button', { name: 'Tell me when it is back' }).click();
  await sheet(page).getByRole('button', { name: 'Yes, text me once' }).click();
  await expect(row.getByText('We will tell you once', { exact: true })).toBeVisible();

  // right after, it can be undone
  await page.getByRole('button', { name: 'Undo' }).click();
  await expect(row.getByRole('button', { name: 'Tell me when it is back' })).toBeVisible();

  // or stopped in its row
  await row.getByRole('button', { name: 'Tell me when it is back' }).click();
  await sheet(page).getByRole('button', { name: 'Yes, text me once' }).click();
  await row.getByRole('button', { name: 'Stop' }).click();
  await expect(page.getByText('Stopped. No text will come for it.')).toBeVisible();
  await expect(row.getByRole('button', { name: 'Tell me when it is back' })).toBeVisible();
});

/** The widths of the other tests that everything fits, with the edges of every layout. */
const WIDTHS = [320, 360, 414, 600, 640, 641, 768, 820, 821, 1000, 1001, 1100, 1101, 1280, 1920];

/** Each step: the size that is sold out, the sheet for a guest, the words, the alert that waits, the account. */
async function eachStep(page: Page, check: () => Promise<void>): Promise<void> {
  await open(page, KURTA_XL);
  await expect(tellMe(page)).toBeVisible();
  await check();

  await tellMe(page).click();
  const signInFirst = sheet(page).getByRole('button', { name: 'Sign in with your phone' });
  await expect(signInFirst).toBeVisible();
  await check();

  await signInFirst.click();
  await askForCode(page, newNumber());
  await useCode(page).click();
  const yes = sheet(page).getByRole('button', { name: 'Yes, text me once' });
  await expect(yes).toBeVisible();
  await check();

  await yes.click();
  await expect(waits(page)).toBeVisible();
  await check();

  await me(page).click();
  await expect(texts(page)).toBeVisible();
  await check();
}

test.describe('every step', () => {
  for (const scheme of ['light', 'dark'] as const) {
    test.describe(scheme, () => {
      test.use({ colorScheme: scheme });

      test('"Tell me when it is back" can be used by everybody', async ({ page }) => {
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
    test(`"Tell me when it is back" fits every screen with ${letters}`, async ({ page, isMobile }) => {
      test.skip(isMobile, 'the widths are set here');
      await eachStep(page, async () => {
        if (wide) await wideLetters(page);
        // a sheet that still slides in would stick out of the screen for a moment
        await stillness(page);
        for (const width of WIDTHS) {
          await page.setViewportSize({ width, height: 800 });
          await fitsTheScreen(page);
        }
        await page.setViewportSize({ width: 1280, height: 800 });
      });
    });
  }
});
