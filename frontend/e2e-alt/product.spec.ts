import type { Locator, Page } from '@playwright/test';

import { expect, heading, open, seenMoving, test, watchMovement } from './test';

const BACKPACK = '/p/rainproof-backpack-24-l';
const BOTTLE = '/p/steel-bottle-750-ml';

/**
 * A finger that slides over the photo, or two fingers on the touchpad of a laptop. The photos fly on after a quick
 * finger, and must stop at the next one; on a touchpad they settle on the photo nearest to where the fingers stopped,
 * so the fingers go at most 1.4 photos: past the next photo, but nearer to it than to the one after.
 */
async function swipe(page: Page, on: Locator, by: number, touch: boolean): Promise<void> {
  const box = await on.boundingBox();
  if (!box) throw new Error('Nothing to swipe on.');
  const x = box.x + box.width / 2;
  const y = box.y + box.height / 2;
  const chrome = await page.context().newCDPSession(page);
  if (touch) {
    // Chrome's own made-up touch swipe moves nothing without a screen, so the finger is made of touch points.
    // It stays on the photo, and it is quick, so that the photos would fly on past the next one.
    const way = Math.sign(by) * Math.min(Math.abs(by), box.width - 40);
    const at = (part: number) => [{ x: x + way / 2 - way * part, y }];
    await chrome.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: at(0) });
    for (let step = 1; step <= 10; step++) {
      await chrome.send('Input.dispatchTouchEvent', { type: 'touchMove', touchPoints: at(step / 10) });
      await page.waitForTimeout(16);
    }
    await chrome.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
  } else {
    const xDistance = -Math.sign(by) * Math.min(Math.abs(by), box.width * 1.4);
    await chrome.send('Input.synthesizeScrollGesture', { x, y, xDistance, yDistance: 0, gestureSourceType: 'mouse' });
  }
  await chrome.detach();
}

/**
 * The photos glide to their place, and a swipe that starts on the way only finishes that glide, as every
 * swipe stops at the next photo. A test is quicker than any finger, so it waits until the photos stand still.
 */
const resting = (strip: Locator) =>
  expect
    .poll(() =>
      strip.evaluate(
        (el) =>
          new Promise<boolean>((done) => {
            const from = el.scrollLeft;
            requestAnimationFrame(() =>
              requestAnimationFrame(() => {
                const at = el.scrollLeft / el.clientWidth;
                done(el.scrollLeft === from && Math.abs(at - Math.round(at)) < 0.01);
              }),
            );
          }),
      ),
    )
    .toBe(true);

test('a colour with several photos shows them one by one', async ({ page, isMobile }) => {
  await open(page, BACKPACK);
  const strip = page.getByRole('region', { name: 'Photos' });
  const small = page.getByRole('group', { name: 'Choose a photo' }).getByRole('button');
  const photo = (name: string | RegExp) => strip.getByRole('img', { name, exact: true });
  await expect(small).toHaveCount(3);
  await expect(small.first()).toHaveAccessibleName('Photo 1 of 3');
  await expect(small.first()).toHaveAttribute('aria-current', 'true');
  await expect(photo('Backpack in orange')).toBeInViewport({ ratio: 0.9 });

  // a press on a small photo
  await small.nth(2).click();
  await expect(photo(/^Carry handle of the backpack in orange/)).toBeInViewport({ ratio: 0.9 });
  await expect(small.nth(2)).toHaveAttribute('aria-current', 'true');
  await expect(small.first()).not.toHaveAttribute('aria-current');

  // the arrow keys
  await strip.focus();
  await page.keyboard.press('ArrowLeft');
  await expect(photo(/^Front pocket of the backpack in orange/)).toBeInViewport({ ratio: 0.9 });
  await expect(small.nth(1)).toHaveAttribute('aria-current', 'true');

  // a swipe goes one photo on, and the photos never stop halfway
  await resting(strip);
  await swipe(page, strip, -600, isMobile);
  await expect(photo('Backpack in orange')).toBeInViewport({ ratio: 0.9 });
  await expect(small.first()).toHaveAttribute('aria-current', 'true');
  await resting(strip);
  await swipe(page, strip, 900, isMobile);
  await expect(photo(/^Front pocket/)).toBeInViewport({ ratio: 0.9 });
  await expect(small.nth(1)).toHaveAttribute('aria-current', 'true');

  // another colour starts again at its first photo. Its photos come in over the old ones, so for a moment both are
  // there: first the new ones must be in, then the old ones gone. On a phone the press on the colour can scroll the
  // page down until the photo is nearly out of sight (with wider letters, as on GitHub), so the page goes back up to it
  await page.getByRole('button', { name: 'Green' }).click();
  await expect(photo('Backpack in green')).toBeAttached();
  await expect(strip).toHaveCount(1);
  await strip.scrollIntoViewIfNeeded();
  await expect(photo('Backpack in green')).toBeInViewport({ ratio: 0.9 });
  await expect(small.first()).toHaveAttribute('aria-current', 'true');
});

test('a colour with one photo has nothing to choose from', async ({ page }) => {
  await open(page, '/p/cotton-kurta');
  await expect(page.locator('shop-gallery img')).toHaveCount(1);
  await expect(page.getByRole('group', { name: 'Choose a photo' })).toHaveCount(0);
  await expect(page.getByRole('region', { name: 'Photos' })).toHaveCount(0);
});

test('a colour changes the photo', async ({ page }) => {
  await open(page, '/p/cotton-kurta');
  const photo = page.locator('shop-product .field img').last();
  await expect(photo).toHaveAttribute('alt', /yellow/i);
  await page.getByRole('button', { name: 'Blue' }).click();
  await expect(photo).toHaveAttribute('alt', /blue/i);
  await expect(page.getByRole('button', { name: 'Blue' })).toHaveAttribute('aria-pressed', 'true');
  await expect(page.getByText('Colour: Blue')).toBeVisible();
});

test('a size that is sold out can be chosen, to be told when it is back', async ({ page }) => {
  await open(page, '/p/cotton-kurta');
  const tellMe = page.getByRole('button', { name: 'Tell me when it is back' });
  await page.getByRole('button', { name: 'XL, sold out' }).click();
  await expect(page.getByRole('button', { name: 'XL, sold out' })).toHaveAttribute('aria-pressed', 'true');
  await expect(page.getByText('Size XL is sold out.')).toBeVisible();
  await expect(tellMe).toBeVisible();
  await page.getByRole('button', { name: 'M', exact: true }).click();
  await expect(page.getByRole('button', { name: 'M', exact: true })).toHaveAttribute('aria-pressed', 'true');
  await expect(tellMe).toHaveCount(0);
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
    await watchMovement(page);
    await page.locator('shop-card', { hasText: 'Cotton kurta' }).getByRole('link').click();
    await expect(heading(page)).toHaveText('Cotton kurta');
    await page.getByRole('button', { name: 'Blue' }).click();
    await page.waitForTimeout(300);
    expect(await seenMoving(page)).toEqual([]);
  });

  test('another photo is there at once', async ({ page }) => {
    await open(page, BACKPACK);
    const strip = page.getByRole('region', { name: 'Photos' });
    await page.getByRole('button', { name: 'Photo 3 of 3' }).click();
    // no gliding: the third photo is in front as soon as the press is over
    expect(await strip.evaluate((e) => e.scrollLeft / e.clientWidth)).toBeCloseTo(2, 2);
  });
});

test('the photo grows into the product page', async ({ page }) => {
  await open(page, '/');
  await watchMovement(page);
  await page.locator('shop-card', { hasText: 'Cotton kurta' }).getByRole('link').click();
  await expect(heading(page)).toHaveText('Cotton kurta');
  await expect.poll(() => seenMoving(page)).toContainEqual(expect.stringContaining('::view-transition-group(photo)'));
});

test.describe('a product in 3D', () => {
  /** What model-viewer tells of itself. */
  type Viewer = HTMLElement & { loaded: boolean; canActivateAR: boolean; getCameraOrbit(): { radius: number } };

  test('turns in the colour that is chosen, and goes back to the photos', async ({ page, isMobile }) => {
    await open(page, BOTTLE);
    const turn = page.getByRole('button', { name: /^Turn it in 3D/ });
    // it says how much there is to fetch, for whoever pays for their data
    await expect(turn).toHaveText(/^Turn it in 3D \d+\.\d MB$/);
    await turn.click();

    const viewer = page.locator('shop-model-view model-viewer');
    await expect(viewer).toHaveAttribute('src', /^\/media\/[0-9a-f-]{36}\/model\.glb$/);
    await expect(viewer).toHaveAttribute('alt', '3D model of the steel water bottle');
    await expect.poll(() => viewer.evaluate((v) => (v as Viewer).loaded), { timeout: 30_000 }).toBe(true);
    await expect(viewer).toHaveClass(/\bon\b/);
    await expect(page.getByRole('progressbar')).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'See it in 3D' })).toHaveAttribute('aria-current', 'true');
    await expect(page.getByRole('group', { name: 'Choose a photo' }).locator('[aria-current]')).toHaveCount(1);
    await expect(
      page.getByText(
        isMobile
          ? 'Drag sideways to turn it. Pinch to bring it closer.'
          : 'Drag to turn it. Ctrl and the wheel bring it closer.',
      ),
    ).toBeVisible();
    // this browser cannot put it in a room, so it offers no such button
    expect(await viewer.evaluate((v) => (v as Viewer).canActivateAR)).toBe(false);
    await expect(page.getByRole('button', { name: 'View in your room' })).toBeHidden();

    // the model wears the colour that is chosen, and stays in 3D meanwhile
    await page.getByRole('button', { name: 'Orange' }).click();
    await expect(viewer).toHaveAttribute('variant-name', 'Orange');
    await page.getByRole('button', { name: 'Black' }).click();
    await expect(viewer).toHaveAttribute('variant-name', 'Black');
    await expect(page.getByText('The 3D model does not come in')).toHaveCount(0);

    await page.getByRole('button', { name: 'Back to the photos' }).click();
    await expect(viewer).toHaveCount(0);
    await expect(turn).toBeFocused();
    await expect(page.getByRole('button', { name: 'See it in 3D' })).not.toHaveAttribute('aria-current');

    // the small "3D" next to the photos opens it again, and a photo closes it
    await page.getByRole('button', { name: 'See it in 3D' }).click();
    await expect(viewer).toBeAttached();
    await page.getByRole('button', { name: 'Photo 2 of 2' }).click();
    await expect(viewer).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Photo 2 of 2' })).toHaveAttribute('aria-current', 'true');
  });

  test('lets the wheel scroll the page, and only with Ctrl brings the model closer', async ({ page, isMobile }) => {
    test.skip(isMobile, 'a phone has no wheel');
    await open(page, BOTTLE);
    await page.getByRole('button', { name: /^Turn it in 3D/ }).click();
    const viewer = page.locator('shop-model-view model-viewer');
    await expect.poll(() => viewer.evaluate((v) => (v as Viewer).loaded), { timeout: 30_000 }).toBe(true);
    const radius = () => viewer.evaluate((v) => (v as Viewer).getCameraOrbit().radius);
    const far = await radius();
    const box = (await viewer.boundingBox())!;
    await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2);

    await page.mouse.wheel(0, 300);
    await expect.poll(() => page.evaluate(() => scrollY)).toBeGreaterThan(0);
    expect(await radius()).toBeCloseTo(far, 5);

    await page.evaluate(() => scrollTo(0, 0));
    await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2);
    await page.keyboard.down('Control');
    await page.mouse.wheel(0, -300);
    await page.keyboard.up('Control');
    await expect.poll(radius).toBeLessThan(far);
  });

  test('says so where the device cannot draw in 3D', async ({ page }) => {
    await page.addInitScript(() => {
      const plain = HTMLCanvasElement.prototype.getContext;
      HTMLCanvasElement.prototype.getContext = function (this: HTMLCanvasElement, kind: string, ...rest: unknown[]) {
        return kind.startsWith('webgl') ? null : plain.call(this, kind as '2d', ...(rest as []));
      } as typeof plain;
    });
    await open(page, BOTTLE);
    await page.getByRole('button', { name: /^Turn it in 3D/ }).click();
    await expect(
      page.getByRole('status').filter({ hasText: 'This device cannot show things in 3D. The photos show it from every side.' }),
    ).toBeVisible();
    await expect(page.locator('model-viewer')).toHaveCount(0);
    await page.getByRole('button', { name: 'Back to the photos' }).click();
    await expect(page.getByRole('region', { name: 'Photos' })).toBeVisible();
  });

  test('is offered only for a product that has a model', async ({ page }) => {
    await open(page, '/p/cotton-kurta');
    await expect(page.getByRole('button', { name: /3D/ })).toHaveCount(0);
  });
});
