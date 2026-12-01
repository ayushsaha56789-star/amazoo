import { expect, heading, open, test } from './test';

const cards = 'shop-wall shop-card';

test('the first page shows products with the price at the door', async ({ page }) => {
  await open(page, '/');
  await expect(heading(page)).toHaveText('What do you need today?');
  await expect(page.locator(cards)).toHaveCount(12);
  const mug = page.locator(cards, { hasText: 'Chai mug' });
  await expect(mug).toContainText('₹298');
  await expect(mug).toContainText('with ₹49 delivery');
});

test('a department shows only its own products', async ({ page }) => {
  await open(page, '/');
  const departments = page.getByRole('navigation', { name: 'Departments' });
  await departments.getByRole('link', { name: 'Kitchen' }).click();
  await expect(page).toHaveURL('/c/kitchen');
  await expect(page.locator(cards, { hasText: 'Chai mug' })).toBeVisible();
  await expect(page.locator(cards, { hasText: 'Cotton kurta' })).toHaveCount(0);
  await expect(departments.getByRole('link', { name: 'Kitchen' })).toHaveAttribute('aria-current', 'page');
  await departments.getByRole('link', { name: 'All', exact: true }).click();
  await expect(page.locator(cards)).toHaveCount(12);
});

test('a card opens its product, and going back keeps the place on the page', async ({ page }) => {
  await open(page, '/');
  const card = page.locator(cards, { hasText: 'Iron kadhai' });
  await card.scrollIntoViewIfNeeded();
  const before = await page.evaluate(() => scrollY);
  expect(before).toBeGreaterThan(100);
  await card.getByRole('link').click();
  await expect(heading(page)).toHaveText('Iron kadhai, 24 cm');
  await expect(heading(page)).toBeFocused();
  expect(await page.evaluate(() => scrollY)).toBe(0);
  await page.getByRole('link', { name: 'Back to the shop' }).click();
  await expect(heading(page)).toHaveText('What do you need today?');
  await expect.poll(() => page.evaluate(() => scrollY)).toBeCloseTo(before, -1);
});

test('a reload keeps the place on the page', async ({ page }) => {
  await open(page, '/');
  await page.evaluate(() => scrollTo(0, 500));
  await page.reload({ waitUntil: 'networkidle' });
  await expect.poll(() => page.evaluate(() => scrollY)).toBeCloseTo(500, -1);
});

test('a product opened by its address has a way to the shop', async ({ page }) => {
  await open(page, '/p/fitness-watch');
  await page.getByRole('link', { name: 'Back to the shop' }).click();
  await expect(page).toHaveURL('/');
  await expect(heading(page)).toHaveText('What do you need today?');
});

test('the places that are not built yet say so', async ({ page }) => {
  await open(page, '/');
  for (const name of ['Videos', 'Wishlist', 'Orders', 'Cart']) {
    await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name }).click();
    await expect(heading(page)).toHaveText(name);
  }
});

test('the keyboard can skip the header', async ({ page }) => {
  await open(page, '/');
  await page.keyboard.press('Tab');
  await expect(page.getByRole('button', { name: 'Skip to the page' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('main')).toBeFocused();
});

test.describe('with scripts off', () => {
  test.use({ javaScriptEnabled: false });

  test('the shop and the products can be read', async ({ page }) => {
    await page.goto('/');
    await expect(page.locator(cards)).toHaveCount(12);
    await page.getByRole('link', { name: 'Cotton kurta' }).click();
    await expect(heading(page)).toHaveText('Cotton kurta');
    await expect(page.getByText('₹899 at your door')).toBeVisible();
    await expect(page.getByText('Country of origin')).toBeVisible();
  });
});

test.describe('when something is missing', () => {
  test.use({ expected: /404|ERR_FAILED|Failed to fetch/ });

  test('an unknown address answers with 404 and a way on', async ({ page }) => {
    for (const path of ['/p/no-such-product', '/c/no-such-department', '/no/such/page']) {
      const answer = await page.goto(path);
      expect(answer?.status()).toBe(404);
      await expect(heading(page)).toHaveText('This page is not here');
    }
    await page.getByRole('link', { name: 'Go to the shop' }).click();
    await expect(page.locator(cards)).toHaveCount(12);
  });

  test('a shop that cannot be reached leaves the person where they are', async ({ page }) => {
    await open(page, '/');
    await page.route('**/api/**', (route) => route.abort());
    const kurta = page.locator(cards, { hasText: 'Cotton kurta' }).getByRole('link');
    await kurta.click();
    await expect(page.getByText('We cannot reach the shop. Check your connection and try again.')).toBeVisible();
    await expect(heading(page)).toHaveText('What do you need today?');
    await page.unroute('**/api/**');
    await kurta.click();
    await expect(heading(page)).toHaveText('Cotton kurta');
  });
});
