import { expect, heading, open, test } from './test';

test('a colour changes the photo', async ({ page }) => {
  await open(page, '/p/cotton-kurta');
  const photo = page.locator('shop-product .field img').last();
  await expect(photo).toHaveAttribute('alt', /yellow/i);
  await page.getByRole('button', { name: 'Blue' }).click();
  await expect(photo).toHaveAttribute('alt', /blue/i);
  await expect(page.getByRole('button', { name: 'Blue' })).toHaveAttribute('aria-pressed', 'true');
  await expect(page.getByText('Colour: Blue')).toBeVisible();
});

test('a size that is sold out cannot be chosen', async ({ page }) => {
  await open(page, '/p/cotton-kurta');
  await expect(page.getByRole('button', { name: 'XL, sold out' })).toBeDisabled();
  await page.getByRole('button', { name: 'M', exact: true }).click();
  await expect(page.getByRole('button', { name: 'M', exact: true })).toHaveAttribute('aria-pressed', 'true');
});

test('the parts of the price are shown', async ({ page }) => {
  await open(page, '/p/chai-mug-320-ml');
  await expect(page.getByText('₹298 at your door')).toBeVisible();
  await expect(page.getByText('₹249 + ₹49 delivery, tax included.')).toBeVisible();
  await expect(page.getByText('Delivery is free from ₹499.')).toBeVisible();
});

test('the page has the price history and everything the label needs', async ({ page }) => {
  await open(page, '/p/wide-umbrella-one-hand-open');
  await expect(page.getByRole('heading', { name: 'Price in the last 30 days (without delivery)' })).toBeVisible();
  for (const line of [
    'Country of origin',
    'Common name',
    'Net quantity',
    'Made by',
    'Consumer care',
    'Maximum retail price',
  ]) {
    await expect(page.locator('dt', { hasText: line })).toBeVisible();
  }
});

test.describe('the PIN code', () => {
  test.use({ expected: /404|422/ });

  test('is checked, changes the day and is kept', async ({ page }) => {
    await open(page, '/p/cotton-kurta');
    const box = page.locator('shop-pin-box');
    await expect(box).toContainText('Bengaluru 560001');
    const day = await box.locator('b').innerText();

    await box.getByRole('button', { name: 'Change' }).click();
    const code = box.getByLabel('PIN code');
    await expect(code).toBeFocused();
    await code.fill('5600');
    await code.press('Enter');
    await expect(box).toContainText('A PIN code has 6 digits.');
    await expect(code).toBeFocused();
    await code.fill('999999');
    await code.press('Enter');
    await expect(box).toContainText('We do not deliver to 999999 yet.');
    await code.fill('700001');
    await code.press('Enter');
    await expect(box).toContainText('Kolkata 700001');
    await expect(box.locator('b')).not.toHaveText(day);
    await expect(box.getByRole('button', { name: 'Change' })).toBeFocused();

    await page.reload({ waitUntil: 'networkidle' });
    await expect(box).toContainText('Kolkata 700001');
  });
});

test.describe('for people who want no movement', () => {
  test.use({ contextOptions: { reducedMotion: 'reduce' } });

  test('pages change at once', async ({ page }) => {
    await open(page, '/');
    await page.evaluate(() => {
      const seen: string[] = ((window as unknown as { seen: string[] }).seen = []);
      const look = () => {
        for (const a of document.getAnimations()) {
          const effect = a.effect as KeyframeEffect;
          const { duration } = effect.getComputedTiming();
          if (Number(duration) > 10) seen.push(`${effect.pseudoElement ?? effect.target?.tagName} ${duration}`);
        }
        requestAnimationFrame(look);
      };
      look();
    });
    await page.locator('shop-card', { hasText: 'Cotton kurta' }).getByRole('link').click();
    await expect(heading(page)).toHaveText('Cotton kurta');
    await page.getByRole('button', { name: 'Blue' }).click();
    await page.waitForTimeout(300);
    expect(await page.evaluate(() => (window as unknown as { seen: string[] }).seen)).toEqual([]);
  });
});

test('the photo grows into the product page', async ({ page }) => {
  await open(page, '/');
  await page.evaluate(() => {
    const seen = ((window as unknown as { seen: Set<string> }).seen = new Set<string>());
    const look = () => {
      for (const a of document.getAnimations()) seen.add(String((a.effect as KeyframeEffect).pseudoElement));
      requestAnimationFrame(look);
    };
    look();
  });
  await page.locator('shop-card', { hasText: 'Cotton kurta' }).getByRole('link').click();
  await expect(heading(page)).toHaveText('Cotton kurta');
  await expect
    .poll(() => page.evaluate(() => [...(window as unknown as { seen: Set<string> }).seen]))
    .toContain('::view-transition-group(photo)');
});
