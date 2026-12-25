import type { Page } from '@playwright/test';

import { bigEnoughToPress, expect, fitsTheScreen, heading, open, test, usableByEverybody } from './test';

const MUG = 'Chai mug, 320 ml';
const KURTA = 'Cotton kurta';
const TRAIN = 'Wooden toy train';

/** The places in the menu. Their names also say how many things are in them. */
const wishlistTab = (page: Page) => page.getByRole('link', { name: /^Wishlist(,|$)/ });
const cartTab = (page: Page) => page.getByRole('link', { name: /^Cart(,|$)/ });
const heart = (page: Page, name: string) => page.getByRole('button', { name: `Save ${name} to your wishlist` });
/** The heart of a product page says in words what it does. */
const addToWishlist = (page: Page) => page.getByRole('button', { name: 'Add to wishlist', exact: true });
const inWishlist = (page: Page) => page.getByRole('button', { name: 'In your wishlist', exact: true });
const row = (page: Page, name: string) => page.getByRole('listitem').filter({ hasText: name });

/** The server has the change: what the page shows at once is also what comes back after a reload. */
const saved = (page: Page) =>
  page.waitForResponse((r) => r.url().includes('/api/shop/wishlist/') && r.request().method() === 'PUT' && r.ok());

/** Saves things with the hearts on the first page, and waits until the server has them. */
async function save(page: Page, ...names: string[]): Promise<void> {
  await open(page, '/');
  for (const name of names) {
    const done = saved(page);
    await heart(page, name).click();
    await done;
  }
}

test('the heart on a product saves it, and the menu counts it', async ({ page }) => {
  await open(page, '/');
  await expect(wishlistTab(page)).toHaveAccessibleName('Wishlist');
  const mug = heart(page, MUG);
  await expect(mug).toHaveAttribute('aria-pressed', 'false');
  await expect(mug).toHaveAttribute('title', 'Add to wishlist');
  const done = saved(page);
  await mug.click();
  await expect(mug).toHaveAttribute('aria-pressed', 'true');
  await expect(mug).toHaveAttribute('title', 'In your wishlist');
  await expect(page.getByText('Saved to your wishlist.')).toBeVisible();
  await expect(wishlistTab(page)).toHaveAccessibleName('Wishlist, 1 thing');

  // a second press takes it out, and Undo puts it back
  await mug.click();
  await expect(mug).toHaveAttribute('aria-pressed', 'false');
  await expect(page.getByText('Removed from your wishlist.')).toBeVisible();
  await expect(wishlistTab(page)).toHaveAccessibleName('Wishlist');
  await page.getByRole('button', { name: 'Undo' }).click();
  await expect(mug).toHaveAttribute('aria-pressed', 'true');
  await expect(wishlistTab(page)).toHaveAccessibleName('Wishlist, 1 thing');

  // it is kept
  await done;
  await page.waitForLoadState('networkidle');
  await page.reload();
  await expect(heart(page, MUG)).toHaveAttribute('aria-pressed', 'true');
  await expect(wishlistTab(page)).toHaveAccessibleName('Wishlist, 1 thing');

  // a saved thing that is in the cart too says so
  await page.getByRole('button', { name: `Add ${MUG} to the cart` }).click();
  await expect(cartTab(page)).toHaveAccessibleName('Cart, 1 thing');
  await wishlistTab(page).click();
  await expect(heading(page)).toHaveText('Wishlist');
  await expect(wishlistTab(page)).toHaveAttribute('aria-current', 'page');
  await expect(row(page, MUG)).toContainText('In your cart.');
  await row(page, MUG).getByRole('button', { name: 'View cart' }).click();
  await expect(page.getByRole('dialog', { name: 'Cart' }).getByRole('link', { name: MUG })).toBeVisible();
});

test('a saved thing moves to the cart with one press, and back with Undo', async ({ page }) => {
  await save(page, MUG);
  await page.getByRole('button', { name: 'View', exact: true }).click();
  await expect(heading(page)).toHaveText('Wishlist');
  await expect(page).toHaveTitle(/^Wishlist - /);
  const mug = row(page, MUG);
  await expect(mug).toContainText('₹249');
  await expect(mug).not.toContainText('from');

  await mug.getByRole('button', { name: 'Move to cart' }).click();
  await expect(page.getByText('Moved to your cart.')).toBeVisible();
  await expect(cartTab(page)).toHaveAccessibleName('Cart, 1 thing');
  await expect(wishlistTab(page)).toHaveAccessibleName('Wishlist');
  await expect(page.getByText('Nothing saved yet.')).toBeVisible();
  // the row that was pressed is gone: the focus is on the heading
  await expect(heading(page)).toBeFocused();

  await page.getByRole('button', { name: 'Undo' }).click();
  await expect(mug.getByRole('button', { name: 'Move to cart' })).toBeVisible();
  await expect(cartTab(page)).toHaveAccessibleName('Cart');
  await expect(wishlistTab(page)).toHaveAccessibleName('Wishlist, 1 thing');
});

test('a saved thing in sizes asks for its size before it moves', async ({ page }) => {
  await save(page, KURTA, MUG);
  await open(page, '/wishlist');
  // the newest first
  await expect(page.getByRole('listitem')).toHaveCount(2);
  await expect(page.getByRole('listitem').first()).toContainText(MUG);
  const kurta = row(page, KURTA);
  await expect(kurta).toContainText('from ₹899');

  await kurta.getByRole('button', { name: 'Choose size' }).click();
  const sheet = page.getByRole('dialog', { name: 'Choose a size' });
  await expect(sheet.getByText('Press a size to move it to your cart.')).toBeVisible();
  await sheet.getByRole('button', { name: /^M\b/ }).click();
  await expect(sheet).toBeHidden();
  await expect(page.getByText('Moved to your cart.')).toBeVisible();
  await expect(cartTab(page)).toHaveAccessibleName('Cart, 1 thing');
  await expect(wishlistTab(page)).toHaveAccessibleName('Wishlist, 1 thing');
  await expect(kurta).toHaveCount(0);
  // the focus went on to the row that is left
  await expect(page.getByRole('link', { name: MUG })).toBeFocused();

  await cartTab(page).click();
  await expect(page.getByRole('dialog', { name: 'Cart' }).getByText('Yellow, size M')).toBeVisible();
});

test('"Move all to cart" moves everything that can go as it is, and one Undo moves it all back', async ({ page }) => {
  await save(page, KURTA, TRAIN, MUG);
  await open(page, '/wishlist');
  await expect(page.getByRole('listitem')).toHaveCount(3);
  const all = page.getByRole('button', { name: 'Move all to cart' });
  await all.click();
  await expect(page.getByText('Moved 2 things to your cart.')).toBeVisible();
  await expect(cartTab(page)).toHaveAccessibleName('Cart, 2 things');
  await expect(wishlistTab(page)).toHaveAccessibleName('Wishlist, 1 thing');
  // the kurta waits for its size, and the focus went on to it
  await expect(page.getByRole('listitem')).toHaveCount(1);
  await expect(page.getByRole('link', { name: KURTA })).toBeFocused();
  await expect(all).toHaveCount(0);

  await page.getByRole('button', { name: 'Undo' }).click();
  await expect(wishlistTab(page)).toHaveAccessibleName('Wishlist, 3 things');
  await expect(cartTab(page)).toHaveAccessibleName('Cart');
  await expect(page.getByRole('listitem')).toHaveCount(3);
  await expect(all).toBeVisible();
});

test('a thing in the cart is saved for later with one press, and Undo puts it back', async ({ page }) => {
  await open(page, '/');
  await page.getByRole('button', { name: `Add ${MUG} to the cart` }).click();
  await page.getByRole('button', { name: 'View cart' }).click();
  const cart = page.getByRole('dialog', { name: 'Cart' });
  const later = cart.getByRole('button', { name: 'Save for later' });
  await later.click();
  await expect(cart.getByText(`${MUG} was moved to your wishlist.`)).toBeVisible();
  const undo = cart.getByRole('button', { name: 'Undo' });
  await expect(undo).toBeFocused();
  await undo.click();
  await expect(cart.getByRole('link', { name: MUG })).toBeFocused();

  // pressed again, it stays in the wishlist
  await later.click();
  await expect(undo).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(cart).toBeHidden();
  await expect(cartTab(page)).toHaveAccessibleName('Cart');
  await expect(wishlistTab(page)).toHaveAccessibleName('Wishlist, 1 thing');
  await page.waitForLoadState('networkidle');
  await open(page, '/wishlist');
  await expect(row(page, MUG).getByRole('button', { name: 'Move to cart' })).toBeVisible();
  await expect(cartTab(page)).toHaveAccessibleName('Cart');
});

test('the wishlist page takes a thing out, and Undo puts it back in its place', async ({ page }) => {
  await save(page, MUG);
  await open(page, '/wishlist');
  await row(page, MUG).getByRole('button', { name: `Take ${MUG} out of the wishlist` }).click();
  const undo = page.getByRole('button', { name: 'Undo' });
  await expect(page.getByText(`${MUG} was taken out.`)).toBeVisible();
  await expect(undo).toBeFocused();
  await expect(wishlistTab(page)).toHaveAccessibleName('Wishlist');
  await undo.click();
  await expect(page.getByRole('link', { name: MUG })).toBeFocused();
  await expect(wishlistTab(page)).toHaveAccessibleName('Wishlist, 1 thing');
});

test('the product page says in words whether a thing is in the wishlist', async ({ page }) => {
  await open(page, '/p/chai-mug-320-ml');
  await expect(inWishlist(page)).toHaveCount(0);
  const done = saved(page);
  await addToWishlist(page).click();
  await expect(inWishlist(page)).toBeVisible();
  await expect(addToWishlist(page)).toHaveCount(0);
  await expect(wishlistTab(page)).toHaveAccessibleName('Wishlist, 1 thing');
  await done;

  // it is still in the wishlist when the page comes again, and a second press takes it out
  await open(page, '/p/chai-mug-320-ml');
  await inWishlist(page).click();
  await expect(addToWishlist(page)).toBeVisible();
  await expect(page.getByText('Removed from your wishlist.')).toBeVisible();
  await expect(wishlistTab(page)).toHaveAccessibleName('Wishlist');
});

test('the product page saves the chosen colour and size', async ({ page }) => {
  await open(page, '/p/cotton-kurta');
  await page.getByRole('group', { name: 'Size' }).getByRole('button', { name: 'L', exact: true }).click();
  await addToWishlist(page).click();
  await expect(inWishlist(page)).toBeVisible();
  await expect(wishlistTab(page)).toHaveAccessibleName('Wishlist, 1 thing');
  await page.getByRole('button', { name: 'View', exact: true }).click();
  await expect(row(page, KURTA)).toContainText('Yellow, size L');
  await expect(row(page, KURTA)).toContainText('₹899');
  await expect(row(page, KURTA).getByRole('button', { name: 'Move to cart' })).toBeVisible();
});

test('an empty wishlist says how to fill it', async ({ page }) => {
  await open(page, '/wishlist');
  await expect(page.getByText('Nothing saved yet.')).toBeVisible();
  await page.getByRole('link', { name: 'Go to the shop' }).click();
  await expect(heading(page)).not.toHaveText('Wishlist');
});

for (const scheme of ['light', 'dark'] as const) {
  test.describe(scheme, () => {
    test.use({ colorScheme: scheme });

    test('the wishlist can be used by everybody', async ({ page }) => {
      await save(page, MUG, KURTA, TRAIN);
      // the hearts further down scrolled the page, and the name of a card can stop half under the top bar, which the
      // check counts as too small to press: it looks at the shop as it is on arrival
      await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }));
      await usableByEverybody(page);
      await bigEnoughToPress(page);
      await open(page, '/wishlist');
      await expect(page.getByRole('listitem')).toHaveCount(3);
      await expect(page.getByRole('button', { name: 'Move all to cart' })).toBeVisible();
      await usableByEverybody(page);
      await bigEnoughToPress(page);
      await fitsTheScreen(page);
      await open(page, '/p/cotton-kurta');
      await expect(inWishlist(page)).toBeVisible();
      await usableByEverybody(page);
      await bigEnoughToPress(page);
      await fitsTheScreen(page);
    });
  });
}
