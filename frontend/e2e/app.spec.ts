import type { Page } from '@playwright/test';

import { bigEnoughToPress, expect, fitsTheScreen, heading, open, test, usableByEverybody } from './test';

/** Usable with a screen reader and by touch, and nothing sticks out of a small screen. */
async function fine(page: Page): Promise<void> {
  // the menu stays at the top of a big screen, and a link half under it would be measured as too small
  await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }));
  await usableByEverybody(page);
  await bigEnoughToPress(page);
  await fitsTheScreen(page);
}

/** The width and height a PNG file says it has, as "192x192". */
function sizeOf(png: Buffer): string {
  expect(png.subarray(1, 4).toString('latin1')).toBe('PNG');
  return `${png.readUInt32BE(16)}x${png.readUInt32BE(20)}`;
}

test('the shop can be kept as an app, with its own name and icons', async ({ page }) => {
  await open(page, '/');
  const shop = (await (await page.request.get('/api/shop')).json()) as { name: string };

  const answer = await page.request.get('/manifest.webmanifest');
  expect(answer.status()).toBe(200);
  expect(answer.headers()['content-type']).toMatch(/^application\/manifest\+json/);
  const app = (await answer.json()) as { icons: { src: string; sizes: string }[] };
  expect(app).toMatchObject({ name: shop.name, short_name: shop.name, start_url: '/', display: 'standalone' });
  expect(app.icons.length).toBeGreaterThanOrEqual(3);
  for (const icon of app.icons) {
    const file = await page.request.get(icon.src);
    expect(file.headers()['content-type']).toBe('image/png');
    expect(sizeOf(await file.body())).toBe(icon.sizes);
  }
  // an iPhone takes the icon of its home screen from the page, not from the app's file
  expect(sizeOf(await (await page.request.get('/apple-touch-icon.png')).body())).toBe('180x180');
  const html = await (await page.request.get('/')).text();
  expect(html).toMatch(/<link rel="manifest" href="manifest\.webmanifest" crossorigin="use-credentials"\s*\/?>/);
  expect(html).toMatch(/<link rel="apple-touch-icon" href="apple-touch-icon\.png"\s*\/?>/);

  // as Chrome reads it: nothing it leaves out, and nothing missing to install the shop
  const chrome = await page.context().newCDPSession(page);
  const read = await chrome.send('Page.getAppManifest', {});
  expect(read.url).toMatch(/\/manifest\.webmanifest$/);
  expect(read.errors).toEqual([]);
  const { installabilityErrors } = await chrome.send('Page.getInstallabilityErrors');
  // a test runs in a window like a private one, where nothing is installed
  expect(installabilityErrors.map((e) => e.errorId).filter((id) => id !== 'in-incognito')).toEqual([]);
});

test('"Get the app" says the steps on every device, and adds the app at a press where the browser can', async ({
  page,
}) => {
  await open(page, '/');
  await page.getByRole('contentinfo').getByRole('link', { name: 'Get the app' }).click();
  await expect(heading(page)).toHaveText('Get the app');
  await expect(page).toHaveTitle(/^Get the app - /);
  for (const name of ['On an Android phone', 'On an iPhone or iPad', 'On a computer', 'Good to know']) {
    await expect(page.getByRole('region', { name })).toBeVisible();
  }
  await expect(page.getByRole('region', { name: 'On an Android phone' })).toContainText('Open this page in Chrome.');
  await expect(page.getByRole('region', { name: 'On an iPhone or iPad' })).toContainText('Add to Home Screen');
  await expect(page.getByRole('button', { name: 'Install the app' })).toHaveCount(0);
  await fine(page);

  // Chrome tells the page that it can add the app, and the person says yes when it asks
  await page.evaluate(() => {
    const offer = Object.assign(new Event('beforeinstallprompt', { cancelable: true }), {
      prompt: () => Promise.resolve(),
      userChoice: Promise.resolve({ outcome: 'accepted' }),
    });
    window.dispatchEvent(offer);
  });
  await expect(page.getByRole('region', { name: 'On this device' })).toBeVisible();
  await fine(page);
  await page.getByRole('button', { name: 'Install the app' }).click();
  await expect(page.getByText('The app is being added. You find it with your other apps.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Install the app' })).toHaveCount(0);
  await page.evaluate(() => window.dispatchEvent(new Event('appinstalled')));
  await expect(page.getByText('The app is added. You find it with your other apps.')).toBeVisible();

  // the page is made on the server too, so it can be read before any script has loaded
  const made = await (await page.request.get('/app')).text();
  expect(made).toContain('Get the app</h1>');
  expect(made).toContain('Add to Home Screen');
});
