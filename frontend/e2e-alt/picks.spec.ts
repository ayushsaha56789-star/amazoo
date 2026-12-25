import type { Browser, Locator, Page } from '@playwright/test';

import { ADMIN, asSampleOwner } from './admin';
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
 * Other things to look at, next to a product and next to the cart: what the shop's team chose to go with it, what at
 * least 3 shoppers bought with it, then more of its department. The orders of other tests may make a row of things
 * bought together, so a test finds the row it means by its words, and a thing by its name in any row.
 */

const MUG_PAGE = '/p/chai-mug-320-ml';
const BOTTLE = 'Steel bottle, 750 ml';
const KADHAI = 'Iron kadhai, 24 cm';
const WATCH = 'Fitness watch';
/** No other test buys these two, so what is bought with them is only what this one buys. */
const HEADPHONES_SLUG = 'wireless-headphones';
const WATCH_SLUG = 'fitness-watch';
/** What the sample shop chose to go with the headphones, in its order. */
const WITH_HEADPHONES = ['Rainproof backpack, 24 L', BOTTLE, 'Everyday shoes', 'Reading lamp, warm light'];
const UMBRELLA = 'Wide umbrella, one-hand open';
/** The products of the sample shop; other tests put products of their own on sale for a while. */
const SAMPLES = [
  UMBRELLA,
  BOTTLE,
  'Reading lamp, warm light',
  'Everyday shoes',
  'Table plant with clay pot',
  MUG,
  'Rainproof backpack, 24 L',
  'Cotton kurta',
  'Wooden toy train',
  'Wireless headphones',
  'Iron kadhai, 24 cm',
  WATCH,
];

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

test('next to every product comes first what the team chose to go with it, and it says so', async ({ page }) => {
  // every product of the sample shop has its own, so no page is without other things to look at
  const wall = await page.request.get('/api/shop/products');
  expect(wall.ok(), await wall.text()).toBe(true);
  const cards: { slug: string; name: string }[] = (await wall.json()).cards;
  const slugs = cards.filter((c) => SAMPLES.includes(c.name)).map((c) => c.slug);
  expect(slugs).toHaveLength(SAMPLES.length);
  for (const slug of slugs) {
    const answer = await page.request.get(`/api/shop/products/${slug}/picks`);
    expect(answer.ok(), await answer.text()).toBe(true);
    const first = (await answer.json()).rows[0];
    expect(first?.reason, slug).toBe('CHOSEN');
    expect(first.cards.length, slug).toBeGreaterThanOrEqual(3);
  }

  await open(page, `/p/${HEADPHONES_SLUG}`);
  const chosen = row(page, 'Goes well with this');
  await expect(picks(page).locator('h2').first()).toHaveText('Goes well with this');
  await expect(chosen.getByText('Chosen by the Amazoo team to go with this.')).toBeVisible();
  for (const [i, name] of WITH_HEADPHONES.entries()) {
    await expect(chosen.locator('shop-card').nth(i)).toContainText(name);
    // a thing is in one row only
    await expect(pick(picks(page), name)).toHaveCount(1);
  }

  // next to the cart, what goes with what is in it
  await putInCart(page, await firstKind(page, HEADPHONES_SLUG), 1);
  await open(page, '/cart');
  const withCart = row(page, 'Goes well with what is in your cart');
  await expect(withCart.getByText('Chosen by the Amazoo team to go with what is in your cart.')).toBeVisible();
  await expect(withCart.locator('shop-card').first()).toContainText(WITH_HEADPHONES[0]);
});

test('the team chooses what goes with a product on the admin website, and the shop shows it', async ({
  page,
  browser,
  isMobile,
}) => {
  test.slow();
  // the phone and the laptop run at the same time: each changes a product of its own
  const product = isMobile ? 'Iron kadhai, 24 cm' : 'Table plant with clay pot';
  const slug = isMobile ? 'iron-kadhai-24-cm' : 'table-plant-with-clay-pot';
  const desk = await browser.newContext();
  const staff = await desk.newPage();
  await asSampleOwner(staff);
  const key = async () =>
    decodeURIComponent((await desk.cookies(ADMIN)).find((c) => c.name === 'XSRF-TOKEN')?.value ?? '');
  const found = await staff.request.get(`${ADMIN}/api/admin/products?${new URLSearchParams({ q: product })}`);
  expect(found.ok(), await found.text()).toBe(true);
  const id: number = (await found.json()).rows.find((r: { name: string }) => r.name === product).id;
  const path = `${ADMIN}/api/admin/products/${id}/goes-with`;
  const before: { id: number; name: string }[] = (await (await staff.request.get(path)).json()).rows;
  expect(before.length).toBeGreaterThanOrEqual(3);
  const [a, b, c] = before.map((r) => r.name);
  // one not in the list yet, the umbrella if it can be
  const extra = SAMPLES.find((n) => n !== product && !before.some((r) => r.name === n))!;
  try {
    await open(staff, `${ADMIN}/products/${id}`);
    const parts = staff.getByRole('navigation', { name: 'Parts of the product' });
    await parts.getByRole('link', { name: 'Goes well with this' }).click();
    const part = staff.getByRole('region', { name: 'Goes well with this' });
    await expect(part.getByRole('heading', { level: 2 })).toBeFocused();
    const chosen = part.getByRole('list', { name: 'Goes well with this, in its order' }).getByRole('listitem');
    await expect(chosen).toHaveCount(before.length);
    await expect(chosen.first()).toContainText(a);

    // the second comes first, and the focus stays on the button that moved it
    await part.getByRole('button', { name: `Move “${b}” earlier` }).click();
    await expect(chosen.first()).toContainText(b);
    await expect(chosen.nth(1)).toContainText(a);
    await expect(part.getByRole('button', { name: `Move “${b}” later` })).toBeFocused();

    // another one is found by its name and added at the end, and the third goes; the list never has fewer than 3, as
    // the test of every product may look at it meanwhile
    await part.getByLabel('Find a product by its name').fill(extra);
    await part.getByLabel('Find a product by its name').press('Enter');
    await part.getByRole('button', { name: `Add “${extra}”` }).click();
    await expect(chosen.last()).toContainText(extra);
    await expect(chosen).toHaveCount(before.length + 1);
    await part.getByRole('button', { name: `Take away “${c}”` }).click();
    await expect(chosen).toHaveCount(before.length);
    await expect(part.getByText(c)).toHaveCount(0);
    await usableByEverybody(staff);

    // the shop shows them in the new order
    await open(page, `/p/${slug}`);
    const shown = row(page, 'Goes well with this').locator('shop-card');
    await expect(shown.nth(0)).toContainText(b);
    await expect(shown.nth(1)).toContainText(a);
    await expect(shown).toHaveCount(before.length);
    await expect(shown.last()).toContainText(extra);
    await expect(row(page, 'Goes well with this').getByText(c)).toHaveCount(0);
  } finally {
    // the next run finds the sample shop as it was
    const back = await staff.request.put(path, {
      data: { ids: before.map((r) => r.id) },
      headers: { 'x-xsrf-token': await key() },
    });
    expect(back.ok(), await back.text()).toBe(true);
    await desk.close();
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
