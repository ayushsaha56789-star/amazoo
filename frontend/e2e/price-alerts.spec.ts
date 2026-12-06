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

/** The sample train costs ₹649 in every colour, and Red is the colour it opens with. */
const TRAIN = '/p/wooden-toy-train';
const THING = 'Wooden toy train, Red';

/** The words a shopper agrees to, which the server keeps with the price alert: it names a thing as its texts do. */
const words = (number: string, price: string) =>
  `We will send one text to the number ending ${number.slice(-2)} when ${THING}, costs ${price} or less, ` +
  'without delivery. Nothing else will be sent.';

// a price that is not lower, or not in whole rupees, is refused by the server, and the browser says so
test.use({ expected: /\b422\b/ });

const sheet = (page: Page) => page.getByRole('dialog', { name: 'Tell me when the price comes down' });
const tellMe = (page: Page) => page.getByRole('button', { name: 'Tell me when the price comes down' });
/** The price box of the sheet: "Your price, in rupees", or "A new price, in rupees" while one waits. */
const price = (page: Page) => sheet(page).getByRole('textbox', { name: /price, in rupees$/ });
const yes = (page: Page) => sheet(page).getByRole('button', { name: 'Yes, text me once' });
/** On the product page, while a price alert waits; the sheet says it with a full stop. */
const waits = (page: Page, price: string) =>
  page.getByText(`We tell you once when it costs ${price} or less`, { exact: true });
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

test('a guest signs in for it, says a price, agrees to the words, and can stop it in the account', async ({ page }) => {
  const number = newNumber();
  await open(page, TRAIN);
  await tellMe(page).click();

  // the text goes to the phone of the account, so a guest signs in first
  await expect(sheet(page).getByText(THING, { exact: true })).toBeVisible();
  await expect(sheet(page).getByText('It costs ₹649 now, without delivery.')).toBeVisible();
  // on a phone the sheet slides up from the bottom, and a tap while it still moves may land beside the button
  await stillness(page);
  await sheet(page).getByRole('button', { name: 'Sign in with your phone' }).click();
  await expect(heading(page)).toHaveText('Sign in');
  await askForCode(page, number);
  await useCode(page).click();

  // back on the train, the sheet comes again, with a price about a tenth lower and the very words to agree to
  await expect(page).toHaveURL(/\/p\/wooden-toy-train(\?|$)/);
  await expect(price(page)).toHaveValue('580');
  await expect(sheet(page).getByText(words(number, '₹580'), { exact: true })).toBeVisible();

  // a price that is not lower, or not in whole rupees, is explained under the box, and there is nothing to agree to
  await price(page).fill('649');
  await expect(sheet(page).getByText('It costs ₹649 now. Please say a lower price.')).toBeVisible();
  await expect(price(page)).toHaveAttribute('aria-invalid', 'true');
  await expect(yes(page)).toBeDisabled();
  await price(page).fill('499.50');
  await expect(sheet(page).getByText('Please say a price in whole rupees, such as 499.')).toBeVisible();
  await expect(yes(page)).toBeDisabled();

  // the shopper's own price
  await price(page).fill('500');
  await expect(sheet(page).getByText(words(number, '₹500'), { exact: true })).toBeVisible();
  await expect(price(page)).not.toHaveAttribute('aria-invalid');
  await yes(page).click();
  await expect(sheet(page)).toBeHidden();
  await expect(page.getByText('We will text you once when it costs ₹500 or less.')).toBeVisible();
  await expect(waits(page, '₹500')).toBeVisible();
  await expect(tellMe(page)).toHaveCount(0);

  // another price takes its place; a screen reader tells this "Change" from the one of the PIN code
  await expect(page.getByRole('button', { name: 'Stop the price alert' })).toBeVisible();
  await page.getByRole('button', { name: 'Change the price' }).click();
  await expect(sheet(page).getByText('We tell you once when it costs ₹500 or less.', { exact: true })).toBeVisible();
  await expect(sheet(page).getByRole('textbox', { name: 'A new price, in rupees' })).toHaveValue('500');
  await price(page).fill('450');
  await expect(sheet(page).getByText(words(number, '₹450'), { exact: true })).toBeVisible();
  await yes(page).click();
  await expect(page.getByText('We will text you once when it costs ₹450 or less.')).toBeVisible();
  await expect(waits(page, '₹450')).toBeVisible();

  // the account lists it, with the price now, and it can be stopped there
  await me(page).click();
  await expect(heading(page)).toHaveText('Your account');
  await expect(texts(page).getByRole('heading', { name: 'When the price comes down' })).toBeVisible();
  // the commas that only a screen reader says may come with a space before them in the name, as in the wishlist
  await expect(
    texts(page).getByRole('link', { name: /^Wooden toy train ?, ?Red ?, ?₹450 or less, now ₹649$/ }),
  ).toBeVisible();
  await texts(page).getByRole('button', { name: 'Stop' }).click();
  await expect(page.getByText('Stopped. No text will come for it.')).toBeVisible();
  await expect(texts(page)).toHaveCount(0);

  // and the train offers it again
  await page.goBack();
  await expect(tellMe(page)).toBeVisible();
  await expect(waits(page, '₹450')).toHaveCount(0);
});

test('a size comes first, a key says yes, and right after, it can be undone', async ({ page }) => {
  await signIn(page, newNumber());
  await open(page, '/p/everyday-shoes');

  // the price is the same in every size, but the text is about one of them
  await tellMe(page).click();
  await expect(page.getByText('Choose a size first.')).toBeVisible();
  await expect(sheet(page)).toBeHidden();
  await page.getByRole('group', { name: 'Size' }).getByRole('button', { name: '8', exact: true }).click();
  await tellMe(page).click();
  await expect(sheet(page).getByText('Everyday shoes, Green, size 8', { exact: true })).toBeVisible();
  await expect(sheet(page).getByText('It costs ₹1,599 now, without delivery.')).toBeVisible();
  await expect(price(page)).toHaveValue('1430');
  await expect(price(page)).toBeFocused();
  await expect(yes(page)).toBeEnabled();
  await page.keyboard.press('Enter');
  await expect(sheet(page)).toBeHidden();
  await expect(page.getByText('We will text you once when it costs ₹1,430 or less.')).toBeVisible();
  await expect(waits(page, '₹1,430')).toBeVisible();

  await page.getByRole('button', { name: 'Undo' }).click();
  await expect(tellMe(page)).toBeVisible();
  await expect(waits(page, '₹1,430')).toHaveCount(0);
});

/** The widths of the other tests that everything fits, with the edges of every layout. */
const WIDTHS = [320, 360, 414, 600, 640, 641, 768, 820, 821, 1000, 1001, 1100, 1101, 1280, 1920];

/** Each step: the link, the sheet for a guest, the words, a price too high, the alert that waits, the account. */
async function eachStep(page: Page, check: () => Promise<void>): Promise<void> {
  await open(page, TRAIN);
  await expect(tellMe(page)).toBeVisible();
  await check();

  await tellMe(page).click();
  const signInFirst = sheet(page).getByRole('button', { name: 'Sign in with your phone' });
  await expect(signInFirst).toBeVisible();
  await check();

  await signInFirst.click();
  await askForCode(page, newNumber());
  await useCode(page).click();
  await expect(yes(page)).toBeEnabled();
  await check();

  await price(page).fill('700');
  await expect(sheet(page).getByText('It costs ₹649 now. Please say a lower price.')).toBeVisible();
  await check();

  await price(page).fill('500');
  await expect(yes(page)).toBeEnabled();
  await yes(page).click();
  await expect(waits(page, '₹500')).toBeVisible();
  await check();

  await me(page).click();
  await expect(texts(page)).toBeVisible();
  await check();
}

test.describe('every step', () => {
  for (const scheme of ['light', 'dark'] as const) {
    test.describe(scheme, () => {
      test.use({ colorScheme: scheme });

      test('"Tell me when the price comes down" can be used by everybody', async ({ page }) => {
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
    test(`"Tell me when the price comes down" fits every screen with ${letters}`, async ({ page, isMobile }) => {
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
