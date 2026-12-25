import { ADMIN, asSampleOwner } from './admin';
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

const pages = {
  'the first page': '/',
  'a department': '/c/kitchen',
  'a search': '/?q=gift+for+my+mother+under+1000&with=colour:red&sort=price',
  'a search that comes close': '/?q=orange+umbrela',
  'a search that finds nothing': '/c/tech?q=xyzzy',
  'a product': '/p/cotton-kurta',
  'a product with several photos': '/p/rainproof-backpack-24-l',
  'a product with a video': '/p/chai-mug-320-ml',
  'the videos': '/videos',
  'the cart': '/cart',
  'the wishlist': '/wishlist',
  'your orders': '/orders',
  'your complaints': '/complaints',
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

    test('the panel to filter and sort can be used by everybody', async ({ page }) => {
      await open(page, '/?with=colour:red');
      await page.getByRole('button', { name: /^Filter and sort/ }).click();
      await expect(page.getByRole('dialog', { name: 'Filter and sort' })).toBeVisible();
      await usableByEverybody(page);
      await bigEnoughToPress(page);
      await fitsTheScreen(page);
    });

    test('what is said about speaking can be used by everybody', async ({ page }) => {
      await page.addInitScript(() => Object.assign(window, { SpeechRecognition: class {} }));
      await open(page, '/');
      await page.getByRole('button', { name: 'Speak instead of typing' }).click();
      await expect(page.getByRole('button', { name: 'Type instead' })).toBeVisible();
      await usableByEverybody(page);
      await bigEnoughToPress(page);
      await fitsTheScreen(page);
    });
  });
}

// Night, chosen on a device that is light (ui theme.ts): every page reads as well in it
for (const look of ['dark']) {
  test.describe(`the ${look} look`, () => {
    test.beforeEach(async ({ page }) => {
      await page.addInitScript((chosen) => {
        try {
          localStorage.setItem('theme', chosen);
        } catch {
          // a page without storage keeps the device's colours
        }
      }, look);
    });

    for (const [name, path] of Object.entries({
      'the first page': '/',
      'a product with a video': '/p/chai-mug-320-ml',
      'the cart': '/cart',
    })) {
      test(`${name} can be used by everybody`, async ({ page }) => {
        await open(page, path);
        await expect(page.locator('html')).toHaveCSS('color-scheme', look);
        await expect(heading(page)).toBeVisible();
        await usableByEverybody(page);
        await bigEnoughToPress(page);
        await fitsTheScreen(page);
      });
    }
  });
}

test('the colours are chosen from a small panel, and stay chosen on this device', async ({
  page,
}) => {
  await open(page, '/');
  const root = page.locator('html');
  await page.getByRole('button', { name: 'Colours: Same as your device' }).click();
  const looks = page.getByRole('group', { name: 'Colours' });
  await expect(looks.getByRole('button')).toHaveText([
    'Same as your device',
    'Day',
    'Night',
  ]);
  await expect(looks.getByRole('button', { name: 'Same as your device' })).toHaveAttribute(
    'aria-pressed',
    'true',
  );
  await usableByEverybody(page);
  await bigEnoughToPress(page);
  await fitsTheScreen(page);

  await looks.getByRole('button', { name: 'Night' }).click();
  await expect(root).toHaveCSS('color-scheme', 'dark');
  await expect(looks.getByRole('button', { name: 'Night' })).toHaveAttribute(
    'aria-pressed',
    'true',
  );
  await page.keyboard.press('Escape');
  await expect(looks).toBeHidden();

  // the next page, and the next visit, start in it before the first paint (index.html)
  await page.reload();
  await expect(root).toHaveCSS('color-scheme', 'dark');
  await expect(page.getByRole('button', { name: 'Colours: Night' })).toBeVisible();

  // Day, and back to the device's own
  await page.getByRole('button', { name: 'Colours: Night' }).click();
  await looks.getByRole('button', { name: 'Day' }).click();
  await expect(root).toHaveCSS('color-scheme', 'light');
  await looks.getByRole('button', { name: 'Same as your device' }).click();
  await expect(root).toHaveCSS('color-scheme', 'light dark');
  expect(await page.evaluate(() => localStorage.getItem('theme'))).toBeNull();
});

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
  await asSampleOwner(page);
  await open(page, ADMIN);
  await expect(page.getByText('The server and the database are running.')).toBeVisible();
});

const widths = [320, 360, 414, 600, 640, 641, 768, 820, 821, 1000, 1001, 1100, 1101, 1280, 1920];

for (const letters of ['its own letters', 'much wider letters']) {
  test(`the shop fits every screen with ${letters}`, async ({ page, isMobile }) => {
    test.skip(isMobile, 'the widths are set here');
    for (const path of [
      '/',
      '/?q=gift+for+my+mother+under+1000',
      '/p/cotton-kurta',
      '/p/rainproof-backpack-24-l',
      '/p/chai-mug-320-ml',
      `${ADMIN}/`,
    ]) {
      await open(page, path);
      if (letters !== 'its own letters') await wideLetters(page);
      for (const width of widths) {
        await page.setViewportSize({ width, height: 800 });
        await fitsTheScreen(page);
      }
    }
  });

  test(`the panel fits every screen with ${letters}`, async ({ page, isMobile }) => {
    test.skip(isMobile, 'the widths are set here');
    await open(page, '/');
    await page.getByRole('button', { name: /^Filter and sort/ }).click();
    if (letters !== 'its own letters') await wideLetters(page);
    for (const width of widths) {
      await page.setViewportSize({ width, height: 800 });
      await stillness(page);
      const cut = await page.getByRole('dialog').evaluate((dialog) => {
        const { right } = dialog.getBoundingClientRect();
        return [dialog, ...dialog.querySelectorAll('*')]
          .filter((e) => e.checkVisibility() && !e.matches('.unseen'))
          .filter((e) => e.getBoundingClientRect().right > Math.min(right, innerWidth) + 0.5)
          .map((e) => `${e.outerHTML.slice(0, 80)} at ${innerWidth}`);
      });
      expect(cut).toEqual([]);
    }
  });
}
