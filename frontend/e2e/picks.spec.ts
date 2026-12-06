import type { Browser, Locator, Page } from '@playwright/test';

import { addMug, MUG, newNumber, order, putInCart, restock } from './buying';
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

/**
 * Other things to look at, next to a product and next to the cart: what at least 3 shoppers bought with it, then more
 * of its department. The orders of other tests may make a row of things bought together, so a test finds the row it
 * means by its words, and a thing by its name in any row.
 */

const MUG_PAGE = '/p/chai-mug-320-ml';
const BOTTLE = 'Steel bottle, 750 ml';
const KADHAI = 'Iron kadhai, 24 cm';
const WATCH = 'Fitness watch';
/** No other test buys these two, so what is bought with them is only what this one buys. */
const HEADPHONES_SLUG = 'wireless-headphones';
const WATCH_SLUG = 'fitness-watch';

const picks = (page: Page) => page.locator('shop-picks');
/** A row of other things, by the words above it. */
const row = (page: Page, title: string) => picks(page).getByRole('region', { name: title, exact: true });
/** The card of a product among other things. */
const pick = (where: Locator, name: string) => where.locator('shop-card', { hasText: name });

/** The first size or colour of a product, as the shop's website knows it. */
async function firstKind(page: Page, slug: string): Promise<number> {
  const answer = await page.request.get(`/api/shop/products/${slug}`);
  expect(answer.ok(), await answer.text()).toBe(true);
  return (await answer.json()).choices[0].id;
}

/** Another shopper, in a browser of their own, orders one of each, cash on delivery, and confirms it with the code. */
async function buyBoth(browser: Browser, baseURL: string, a: number, b: number): Promise<void> {
  const context = await browser.newContext({ baseURL, locale: 'en-IN', timezoneId: 'Asia/Kolkata' });
  try {
    const page = await context.newPage();
    await putInCart(page, a, 1);
    await putInCart(page, b, 1);
    await open(page, '/checkout');
    await order(page, newNumber());
  } finally {
    await context.close();
  }
}

test('next to a product come more of its department, and a press on one opens it', async ({ page }) => {
  await open(page, MUG_PAGE);
  await expect(row(page, 'More in Kitchen')).toBeVisible();
  await expect(pick(picks(page), BOTTLE)).toBeVisible();
  // the product itself is not among them
  await expect(pick(picks(page), MUG)).toHaveCount(0);

  await pick(picks(page), BOTTLE).getByRole('link').click();
  await expect(heading(page)).toHaveText(BOTTLE);
  await expect(pick(picks(page), KADHAI)).toBeVisible();
  await expect(pick(picks(page), BOTTLE)).toHaveCount(0);
});

test('next to the cart come other things for what is in it, and one goes in with a press where it is', async ({
  page,
}) => {
  // nothing in the cart, nothing to go with it
  await open(page, '/cart');
  await expect(page.getByText('Your cart is empty.')).toBeVisible();
  await expect(picks(page).getByRole('region')).toHaveCount(0);

  await addMug(page);
  await open(page, '/cart');
  const bottle = pick(picks(page), BOTTLE);
  await expect(bottle).toBeVisible();
  await expect(pick(picks(page), MUG)).toHaveCount(0);

  // its + puts it in the cart; the row stays as it is, so the hand finds the same card, now with "− 1 +"
  await bottle.getByRole('button', { name: `Add ${BOTTLE} to the cart` }).focus();
  await page.keyboard.press('Enter');
  const pill = bottle.getByRole('group', { name: `${BOTTLE} in the cart` });
  await expect(pill.getByRole('button', { name: 'One more' })).toBeFocused();
  await expect(page.locator('shop-cart-page shop-cart-lines')).toContainText(BOTTLE);
});

test('what 3 shoppers bought with a thing comes first, next to it and next to the cart', async ({
  page,
  browser,
  baseURL,
}) => {
  test.slow();
  const headphones = await firstKind(page, HEADPHONES_SLUG);
  const watch = await firstKind(page, WATCH_SLUG);
  try {
    for (let shopper = 0; shopper < 3; shopper++) await buyBoth(browser, baseURL!, headphones, watch);

    await open(page, `/p/${HEADPHONES_SLUG}`);
    const together = row(page, 'Often bought with this');
    await expect(together.locator('shop-card').first()).toContainText(WATCH);

    await putInCart(page, headphones, 1);
    await open(page, '/cart');
    const withCart = row(page, 'Often bought with what is in your cart');
    await expect(withCart.locator('shop-card').first()).toContainText(WATCH);
  } finally {
    // the next run finds the sample shop as it was
    await restock(browser, headphones);
    await restock(browser, watch);
  }
});

/** The widths of the other tests that everything fits, with the edges of every layout. */
const WIDTHS = [320, 360, 414, 600, 640, 641, 768, 820, 821, 1000, 1001, 1100, 1101, 1280, 1920];

/** Both places: next to a product, and next to a cart with a thing in it. */
async function eachPlace(page: Page, check: () => Promise<void>): Promise<void> {
  await open(page, MUG_PAGE);
  await expect(row(page, 'More in Kitchen')).toBeVisible();
  await check();

  await addMug(page);
  await open(page, '/cart');
  await expect(pick(picks(page), BOTTLE)).toBeVisible();
  await check();
}

test.describe('both places', () => {
  for (const scheme of ['light', 'dark'] as const) {
    test.describe(scheme, () => {
      test.use({ colorScheme: scheme });

      test('other things to look at can be used by everybody', async ({ page }) => {
        await eachPlace(page, async () => {
          // the menu stays at the top of a big screen, and a button half under it would be measured as too small
          await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }));
          await usableByEverybody(page);
          await bigEnoughToPress(page);
          await fitsTheScreen(page);
        });
      });
    });
  }

  for (const wide of [false, true]) {
    const letters = wide ? 'much wider letters' : 'its own letters';
    test(`other things to look at fit every screen with ${letters}`, async ({ page, isMobile }) => {
      test.skip(isMobile, 'the widths are set here');
      await eachPlace(page, async () => {
        if (wide) await wideLetters(page);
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
