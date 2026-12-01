import { bigEnoughToPress, expect, fitsTheScreen, heading, open, test, usableByEverybody } from './test';

const ADMIN = 'http://localhost:4201';

const pages = {
  'the first page': '/',
  'a department': '/c/kitchen',
  'a product': '/p/cotton-kurta',
  'a place that is not built yet': '/cart',
  'a page that is not here': '/p/no-such-product',
  'the admin website': `${ADMIN}/`,
};

test.use({ expected: /404/ });

for (const scheme of ['light', 'dark'] as const) {
  test.describe(scheme, () => {
    test.use({ colorScheme: scheme });

    for (const [name, path] of Object.entries(pages)) {
      test(`${name} can be used by everybody`, async ({ page }) => {
        await open(page, path);
        await expect(heading(page)).toBeVisible();
        await usableByEverybody(page);
        await bigEnoughToPress(page);
        await fitsTheScreen(page);
      });
    }
  });
}

test('the PIN box and its mistake can be used by everybody', async ({ page }) => {
  await open(page, '/p/cotton-kurta');
  await page.getByRole('button', { name: 'Change' }).click();
  await page.getByLabel('PIN code').fill('12');
  await page.getByRole('button', { name: 'Check' }).click();
  await expect(page.getByText('A PIN code has 6 digits.')).toBeVisible();
  await usableByEverybody(page);
  await bigEnoughToPress(page);
  await fitsTheScreen(page);
});

test('the admin website shows that everything runs', async ({ page }) => {
  await open(page, ADMIN);
  await expect(page.getByText('The server and the database are running.')).toBeVisible();
});

test('the shop fits every screen between a small phone and a large monitor', async ({ page, isMobile }) => {
  test.skip(isMobile, 'the widths are set here');
  for (const path of ['/', '/p/cotton-kurta']) {
    await open(page, path);
    for (const width of [320, 360, 414, 600, 640, 641, 768, 820, 821, 1000, 1001, 1280, 1920]) {
      await page.setViewportSize({ width, height: 800 });
      await fitsTheScreen(page);
    }
  }
});
