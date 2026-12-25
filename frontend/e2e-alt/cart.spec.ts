import type { Page } from '@playwright/test';

import { bigEnoughToPress, expect, fitsTheScreen, heading, open, test, usableByEverybody } from './test';

const MUG = 'Chai mug, 320 ml';

/** The cart in the menu. Its name also says how many things are in it. */
const cartTab = (page: Page) => page.getByRole('link', { name: /^Cart(,|$)/ });
const addMug = (page: Page) => page.getByRole('button', { name: `Add ${MUG} to the cart` });
const drawer = (page: Page) => page.getByRole('dialog', { name: 'Cart' });

/** The server has the change: what the page shows at once is also what comes back after a reload. */
const saved = (page: Page) =>
  page.waitForResponse((r) => r.url().includes('/api/shop/cart/') && r.request().method() === 'PUT' && r.ok());

test('a press on + puts a thing in the cart, and the menu counts it', async ({ page }) => {
  await open(page, '/');
  await expect(cartTab(page)).toHaveAccessibleName('Cart');
  await addMug(page).click();
  await expect(page.getByText('Added to your cart.')).toBeVisible();
  await expect(cartTab(page)).toHaveAccessibleName('Cart, 1 thing');

  // the + became "− 1 +" on the photo
  const counter = page.getByRole('group', { name: `${MUG} in the cart` });
  await expect(counter.getByRole('status')).toHaveAccessibleName('1 in the cart');
  // a second tap right after the first is the same wish; a moment later it is one more
  await page.waitForTimeout(400);
  await counter.getByRole('button', { name: 'One more' }).click();
  await expect(cartTab(page)).toHaveAccessibleName('Cart, 2 things');
  await expect(counter.getByRole('status')).toHaveAccessibleName('2 in the cart');
  await counter.getByRole('button', { name: 'One less' }).click();
  await expect(cartTab(page)).toHaveAccessibleName('Cart, 1 thing');

  // at 1 the − is a bin, and what was taken out can be put back
  await counter.getByRole('button', { name: 'Take it out' }).click();
  await expect(page.getByText(`${MUG} was taken out.`)).toBeVisible();
  await expect(cartTab(page)).toHaveAccessibleName('Cart');
  await expect(addMug(page)).toBeVisible();
  await page.getByRole('button', { name: 'Undo' }).click();
  await expect(cartTab(page)).toHaveAccessibleName('Cart, 1 thing');
  await expect(counter.getByRole('status')).toHaveAccessibleName('1 in the cart');
});

test('a thing that comes in sizes asks for the size first', async ({ page }) => {
  await open(page, '/');
  await page.getByRole('button', { name: 'Add Cotton kurta to the cart' }).click();
  const sheet = page.getByRole('dialog', { name: 'Choose a size' });
  await expect(sheet.getByText('Cotton kurta, Yellow')).toBeVisible();

  // a size that is sold out says so, also over the sheet, and puts nothing in
  const xl = sheet.getByRole('button', { name: /^XL\b/ });
  await expect(xl).toBeDisabled();
  await xl.press('Enter');
  await expect(sheet.getByText('Size XL is sold out.')).toBeVisible();
  await expect(cartTab(page)).toHaveAccessibleName('Cart');

  await sheet.getByRole('button', { name: /^M\b/ }).click();
  // while the sheet slides away, the message is already there, once, and can be pressed
  await page.getByRole('button', { name: 'View cart' }).click();
  await expect(sheet).toBeHidden();
  await expect(cartTab(page)).toHaveAccessibleName('Cart, 1 thing');
  await expect(drawer(page).getByRole('link', { name: 'Cotton kurta' })).toBeVisible();
  await expect(drawer(page).getByText('Yellow, size M')).toBeVisible();
});

test('the cart says what it comes to, and how far it is to free delivery', async ({ page }) => {
  await open(page, '/');
  await addMug(page).click();
  await page.getByRole('button', { name: 'View cart' }).click();
  const cart = drawer(page);
  await expect(cart.getByText('Add ₹250 more for free delivery.')).toBeVisible();
  await expect(cart).toContainText(/Items \(1\)\s*₹249/);
  await expect(cart).toContainText(/Delivery\s*₹49/);
  await expect(cart).toContainText(/To pay in cash\s*₹298/);

  const more = cart.getByRole('button', { name: 'One more' });
  await more.click();
  await expect(cart.getByText('Add ₹1 more for free delivery.')).toBeVisible();
  await expect(cart).toContainText(/To pay in cash\s*₹547/);
  await more.click();
  await expect(cart.getByText('Delivery is free.')).toBeVisible();
  await expect(cart).toContainText(/Items \(3\)\s*₹747/);
  await expect(cart).toContainText(/Delivery\s*Free/);
  await expect(cart).toContainText(/To pay in cash\s*₹747/);
  await expect(cart.getByText('₹249 each')).toBeVisible();

  // the checkout says the same
  await cart.getByRole('button', { name: 'Go to checkout' }).click();
  await expect(heading(page)).toHaveText('Checkout');
  await expect(cart).toBeHidden();
  await expect(page.getByRole('complementary', { name: 'Your order' })).toContainText(/To pay in cash\s*₹747/);
});

test('the cart is kept, and another tab shows it too', async ({ page, context }) => {
  await open(page, '/');
  const other = await context.newPage();
  await open(other, '/videos');
  const done = saved(page);
  await addMug(page).click();
  await done;
  await expect(cartTab(other)).toHaveAccessibleName('Cart, 1 thing');
  await page.reload();
  await expect(cartTab(page)).toHaveAccessibleName('Cart, 1 thing');
});

test('the cart has a page of its own, where a thing taken out can come back', async ({ page }) => {
  await open(page, '/cart');
  await expect(heading(page)).toHaveText('Cart');
  await expect(page.getByText('Your cart is empty.')).toBeVisible();
  await expect(cartTab(page)).toHaveAttribute('aria-current', 'page');
  await page.getByRole('link', { name: 'Go to the shop' }).click();
  await expect(heading(page)).not.toHaveText('Cart');

  const done = saved(page);
  await addMug(page).click();
  await done;
  await open(page, '/cart');
  const line = page.getByRole('listitem').filter({ hasText: MUG });
  await expect(line).toContainText('₹249');
  await expect(page).toHaveTitle(/^Cart - /);

  await line.getByRole('button', { name: 'Take it out' }).click();
  const undo = page.getByRole('button', { name: 'Undo' });
  await expect(page.getByText(`${MUG} was taken out.`)).toBeVisible();
  await expect(undo).toBeFocused();
  await expect(cartTab(page)).toHaveAccessibleName('Cart');
  await undo.click();
  await expect(page.getByRole('link', { name: MUG })).toBeFocused();
  await expect(cartTab(page)).toHaveAccessibleName('Cart, 1 thing');
});

test('the cart works with the keyboard alone', async ({ page }) => {
  await open(page, '/');
  await addMug(page).focus();
  await page.keyboard.press('Enter');
  // the pressed + became the counter, and the focus is on its new +
  const counter = page.getByRole('group', { name: `${MUG} in the cart` });
  await expect(counter.getByRole('button', { name: 'One more' })).toBeFocused();

  await cartTab(page).focus();
  await page.keyboard.press('Enter');
  await expect(drawer(page).getByRole('link', { name: MUG })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(drawer(page)).toBeHidden();
  await expect(cartTab(page)).toBeFocused();

  // a tap beside the drawer closes it too: once it is in place, above it on a phone and left of it on a laptop (a fixed
  // spot can be on the drawer itself, when it holds more)
  await cartTab(page).click();
  const sheet = drawer(page);
  await expect(sheet).toBeVisible();
  await sheet.evaluate(async (d) => {
    await Promise.all(d.getAnimations().map((a) => a.finished));
  });
  const box = await sheet.boundingBox();
  if (!box) throw new Error('The cart is not on the screen.');
  await page.mouse.click(Math.max(box.x / 2, 5), Math.max(box.y / 2, 5));
  await expect(sheet).toBeHidden();
});

test('the product page puts the chosen kind in the cart', async ({ page }) => {
  await open(page, '/p/chai-mug-320-ml');
  await page.getByRole('button', { name: 'Add to cart' }).click();
  await expect(cartTab(page)).toHaveAccessibleName('Cart, 1 thing');
  await expect(page.getByRole('group', { name: `${MUG} in the cart` }).getByRole('status')).toHaveAccessibleName(
    '1 in the cart',
  );

  // a kurta needs a size first
  await open(page, '/p/cotton-kurta');
  const add = page.getByRole('button', { name: 'Add to cart' });
  const size = (s: string) => page.getByRole('group', { name: 'Size' }).getByRole('button', { name: s, exact: true });
  await add.click();
  await expect(page.getByText('Choose a size first.')).toBeVisible();
  await expect(size('S')).toBeFocused();
  await expect(cartTab(page)).toHaveAccessibleName('Cart, 1 thing');

  await size('M').click();
  await add.click();
  await expect(cartTab(page)).toHaveAccessibleName('Cart, 2 things');
  const counter = page.getByRole('group', { name: 'Cotton kurta in the cart' });
  await expect(counter.getByRole('status')).toHaveAccessibleName('1 in the cart');

  // every size has its own count
  await size('L').click();
  await expect(add).toBeVisible();
  await size('M').click();
  await expect(counter.getByRole('status')).toHaveAccessibleName('1 in the cart');
});

for (const scheme of ['light', 'dark'] as const) {
  test.describe(scheme, () => {
    test.use({ colorScheme: scheme });

    test('the cart can be used by everybody', async ({ page }) => {
      const fine = async () => {
        await usableByEverybody(page);
        await bigEnoughToPress(page);
        await fitsTheScreen(page);
      };
      await open(page, '/');
      await page.getByRole('button', { name: 'Add Cotton kurta to the cart' }).click();
      const sizes = page.getByRole('dialog', { name: 'Choose a size' });
      await expect(sizes.getByRole('button', { name: /^S\b/ })).toBeVisible();
      await fine();

      await sizes.getByRole('button', { name: /^S\b/ }).click();
      await expect(sizes).toBeHidden();
      await addMug(page).click();
      await page.getByRole('button', { name: 'View cart' }).click();
      await expect(drawer(page).getByRole('link', { name: MUG })).toBeVisible();
      await fine();

      await page.keyboard.press('Escape');
      await open(page, '/cart');
      // its two lines, not the other things to look at under them
      await expect(page.locator('shop-cart-page shop-cart-lines').getByRole('listitem')).toHaveCount(2);
      await fine();
    });
  });
}
