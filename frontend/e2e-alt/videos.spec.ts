import type { Page } from '@playwright/test';

import { expect, fitsTheScreen, heading, open, seenMoving, stillness, test, watchMovement, wideLetters } from './test';

const MUG = '/videos/chai-mug-320-ml';
const reels = (page: Page) => page.locator('shop-reel');
const reel = (page: Page, name: string) => reels(page).filter({ hasText: name });

/** The names of the products whose video runs right now. */
const playing = (page: Page) =>
  page.evaluate(() =>
    [...document.querySelectorAll('video')]
      .filter((v) => !v.paused && v.currentTime > 0)
      .map((v) => v.closest('shop-reel, li')?.querySelector('h2, .name')?.firstChild?.textContent),
  );
/** The product in front of the person. */
const here = (page: Page) =>
  page.evaluate(() => {
    const feed = document.querySelector('.feed')?.getBoundingClientRect();
    if (!feed) return null;
    return [...document.querySelectorAll('shop-reel')]
      .filter((r) => Math.abs(r.getBoundingClientRect().top - feed.top) < 2)
      .map((r) => r.querySelector('h2')!.textContent)[0];
  });

/** Every video file that is asked for. */
function loaded(page: Page): Set<string> {
  const all = new Set<string>();
  page.on('request', (r) => r.url().endsWith('.mp4') && all.add(r.url().split('/').slice(-2)[0]));
  return all;
}

/** One movement of the thumb upwards. */
async function swipe(page: Page, distance = -420): Promise<void> {
  const cdp = await page.context().newCDPSession(page);
  await cdp.send('Input.synthesizeScrollGesture', { x: 180, y: 480, yDistance: distance, speed: 1600 });
}

test('only the video on the screen plays, without sound, and only that one is loaded', async ({ page, isMobile }) => {
  const files = loaded(page);
  await open(page, '/videos');
  await expect(reels(page)).toHaveCount(12);
  await expect.poll(() => playing(page)).toEqual(['Wide umbrella, one-hand open']);
  expect(files.size).toBe(1);
  expect(await page.evaluate(() => [...document.querySelectorAll('video')].every((v) => v.muted))).toBe(true);

  if (isMobile) await swipe(page);
  else await page.keyboard.press('ArrowDown');
  await expect.poll(() => playing(page)).toEqual(['Steel bottle, 750 ml']);
  await expect(page).toHaveURL('/videos/steel-bottle-750-ml');
  expect(files.size).toBe(2);

  if (isMobile) await swipe(page, 420);
  else await page.keyboard.press('ArrowUp');
  await expect.poll(() => playing(page)).toEqual(['Wide umbrella, one-hand open']);
});

test('one quick swipe moves one video further, never more', async ({ page, isMobile }) => {
  test.skip(!isMobile, 'for the thumb');
  await open(page, '/videos');
  const cdp = await page.context().newCDPSession(page);
  await cdp.send('Input.synthesizeScrollGesture', { x: 180, y: 600, yDistance: -500, speed: 9000, preventFling: false });
  await expect.poll(() => here(page)).toBe('Steel bottle, 750 ml');
  await page.waitForTimeout(700);
  expect(await here(page)).toBe('Steel bottle, 750 ml');
});

test('a video can be stopped with its button and with a tap on the picture', async ({ page }) => {
  await open(page, '/videos');
  await expect.poll(() => playing(page)).toHaveLength(1);
  const first = reel(page, 'Wide umbrella');
  await first.getByRole('button', { name: 'Stop the video of Wide umbrella' }).click();
  await expect.poll(() => playing(page)).toEqual([]);
  await first.getByRole('button', { name: 'Play the video of Wide umbrella' }).click();
  await expect.poll(() => playing(page)).toHaveLength(1);
  await first.locator('.frame').click({ position: { x: 100, y: 300 } });
  await expect.poll(() => playing(page)).toEqual([]);
  // the bar shows how far it has come
  await expect(first.locator('.bar i')).not.toHaveAttribute('style', /scaleX\(0\)/);
});

test('Back from a product leads to the same video', async ({ page }) => {
  await open(page, '/videos');
  for (const name of ['Steel bottle, 750 ml', 'Reading lamp, warm light']) {
    await page.keyboard.press('ArrowDown');
    await expect.poll(() => here(page)).toBe(name);
  }
  await reel(page, 'Reading lamp').getByRole('link', { name: 'See the product' }).click();
  await expect(heading(page)).toHaveText('Reading lamp, warm light');
  await page.goBack();
  await expect.poll(() => here(page)).toBe('Reading lamp, warm light');
  await expect.poll(() => playing(page)).toEqual(['Reading lamp, warm light']);
  await expect(reels(page).first()).toContainText('Wide umbrella');
  await stillness(page);
  await page.keyboard.press('ArrowUp');
  await expect.poll(() => here(page)).toBe('Steel bottle, 750 ml');
});

test('the product page leads to its video and the video back', async ({ page }) => {
  await open(page, '/p/chai-mug-320-ml');
  await watchMovement(page);
  await page.getByRole('link', { name: 'Watch it move' }).click();
  await expect(page).toHaveURL(MUG);
  await expect.poll(() => playing(page)).toEqual(['Chai mug, 320 ml']);
  expect((await seenMoving(page)).join(' ')).toContain('view-transition-group(photo)');
  await page.goBack();
  await expect(heading(page)).toHaveText('Chai mug, 320 ml');
});

test('a link to a video opens it first, and a reload stays there', async ({ page }) => {
  await open(page, MUG);
  expect(await here(page)).toBe('Chai mug, 320 ml');
  await page.keyboard.press('ArrowDown');
  await expect.poll(() => here(page)).toBe('Rainproof backpack, 24 L');
  await page.reload({ waitUntil: 'networkidle' });
  await expect.poll(() => here(page)).toBe('Rainproof backpack, 24 L');
  await expect.poll(() => playing(page)).toEqual(['Rainproof backpack, 24 L']);
});

test('the keyboard goes along with the videos', async ({ page, isMobile }) => {
  test.skip(isMobile, 'for the keyboard');
  await open(page, '/videos');
  await reel(page, 'Wide umbrella').getByRole('button').focus();
  await page.keyboard.press('PageDown');
  await expect(reel(page, 'Steel bottle').getByRole('button')).toBeFocused();
  await expect.poll(() => here(page)).toBe('Steel bottle, 750 ml');
  await page.keyboard.press('Space');
  await expect(reel(page, 'Steel bottle').getByRole('button')).toHaveAccessibleName(/^Play/);
  await page.keyboard.press('Tab');
  await expect(reel(page, 'Steel bottle').getByRole('link', { name: 'See the product' })).toBeFocused();
});

test('a product without a video is complete', async ({ page }) => {
  // every sample product has a film: here the shop answers for the kurta as if it had none
  await page.route(/\/api\/shop\/products\/cotton-kurta$/, async (route) => {
    const response = await route.fetch();
    await route.fulfill({ response, json: { ...(await response.json()), videos: [] } });
  });
  await open(page, '/c/wear');
  await page.locator('shop-card').filter({ hasText: 'Cotton kurta' }).getByRole('link').first().click();
  await expect(heading(page)).toHaveText('Cotton kurta');
  await expect(page.getByRole('link', { name: 'Watch it move' })).toHaveCount(0);
  await expect(page.locator('video')).toHaveCount(0);
});

test('the row on the first page plays what the mouse or the keyboard is on', async ({ page, isMobile }) => {
  const files = loaded(page);
  await open(page, '/');
  const row = page.getByRole('region', { name: 'See it move before you buy' });
  await expect(row.getByRole('listitem')).toHaveCount(6);
  await row.scrollIntoViewIfNeeded();
  await page.waitForTimeout(300);
  expect(files.size).toBe(0);

  const mug = row.getByRole('link', { name: /^Chai mug, 320 ml ?, video of 12 seconds$/ });
  if (!isMobile) {
    await mug.hover();
    await expect.poll(() => playing(page)).toEqual(['Chai mug, 320 ml']);
    await row.getByRole('heading').hover();
    await expect.poll(() => playing(page)).toEqual([]);
    expect(files.size).toBe(1);
  }
  await watchMovement(page);
  await mug.click();
  await expect(page).toHaveURL(MUG);
  await expect.poll(() => playing(page)).toEqual(['Chai mug, 320 ml']);
  expect((await seenMoving(page)).join(' ')).toContain('view-transition-group(photo)');
  await page.goBack();
  await expect(mug).toBeInViewport();
  await page.getByRole('link', { name: 'All videos' }).click();
  await expect(page).toHaveURL('/videos');
});

test.describe('a video does not start by itself', () => {
  const starts = async (page: Page) => {
    await open(page, '/videos');
    await page.waitForTimeout(500);
    return playing(page);
  };
  const play = (page: Page) => page.getByRole('button', { name: 'Play the video of Wide umbrella' });

  test.describe('for people who want no movement', () => {
    test.use({ contextOptions: { reducedMotion: 'reduce' } });

    test('but can be played', async ({ page, isMobile }) => {
      const files = loaded(page);
      expect(await starts(page)).toEqual([]);
      expect(files.size).toBe(0);
      await play(page).click();
      await expect.poll(() => playing(page)).toHaveLength(1);
      await page.keyboard.press('ArrowDown');
      await expect.poll(() => here(page)).toBe('Steel bottle, 750 ml');
      await expect.poll(() => playing(page)).toEqual([]);
      if (isMobile) return;
      await open(page, '/');
      await page.getByRole('link', { name: /^Chai mug, 320 ml ?, video/ }).hover();
      await page.waitForTimeout(300);
      expect(await playing(page)).toEqual([]);
    });
  });

  test('for people who save data', async ({ page }) => {
    await page.addInitScript(() => Object.defineProperty(navigator, 'connection', { value: { saveData: true } }));
    const files: string[] = [];
    page.on('request', (r) => r.url().endsWith('.mp4') && files.push(r.url()));
    expect(await starts(page)).toEqual([]);
    expect(files).toEqual([]);
    await play(page).click();
    await expect.poll(() => playing(page)).toHaveLength(1);
    expect(files[0]).toMatch(/360\.mp4$/);
  });

  test('when the browser does not allow it', async ({ page }) => {
    await page.addInitScript(() => {
      const real = HTMLMediaElement.prototype.play;
      let asked = 0;
      HTMLMediaElement.prototype.play = function () {
        return asked++ ? real.call(this) : Promise.reject(new DOMException('no', 'NotAllowedError'));
      };
    });
    expect(await starts(page)).toEqual([]);
    await play(page).click();
    await expect.poll(() => playing(page)).toHaveLength(1);
  });
});

test('many videos come as the person goes on, and Back finds all of them', async ({ page }) => {
  await page.route(/\/api\/shop\/videos/, async (route) => {
    const response = await route.fetch();
    const answer = await response.json();
    const second = new URL(route.request().url()).searchParams.get('page') === '1';
    const part = second ? answer.reels : answer.reels.slice(0, 4);
    if (second) answer.reels = (await (await page.request.get('/api/shop/videos')).json()).reels.slice(4);
    else answer.reels = part;
    await route.fulfill({ response, json: { ...answer, more: !second } });
  });
  await open(page, '/c/wear');
  await page.getByRole('link', { name: 'Videos' }).first().click();
  await expect(reels(page)).toHaveCount(4);
  await page.keyboard.press('ArrowDown');
  await expect(reels(page)).toHaveCount(12);
  for (const name of ['Reading lamp, warm light', 'Everyday shoes', 'Table plant with clay pot', 'Chai mug, 320 ml']) {
    await page.keyboard.press('ArrowDown');
    await expect.poll(() => here(page)).toBe(name);
  }
  await reel(page, 'Chai mug').getByRole('link', { name: 'See the product' }).click();
  await expect(heading(page)).toHaveText('Chai mug, 320 ml');
  await page.goBack();
  await expect(reels(page)).toHaveCount(12);
  await expect.poll(() => here(page)).toBe('Chai mug, 320 ml');
});

test('a shop without videos says so', async ({ page }) => {
  await page.route(/\/api\/shop\/videos/, (route) => route.fulfill({ json: { reels: [], more: false } }));
  await open(page, '/c/wear');
  await page.getByRole('link', { name: 'Videos' }).first().click();
  await expect(page.getByText('No product has a video yet.')).toBeVisible();
  await page.getByRole('link', { name: 'Go to the shop' }).click();
  await expect(page.locator('shop-card')).toHaveCount(12);
  await expect(page.locator('shop-strip')).toHaveCount(0);
});

test.describe('before any script has loaded', () => {
  test.use({ javaScriptEnabled: false });

  test('the videos have the buttons of the browser and everything can be read', async ({ page }) => {
    await page.goto('/');
    await page.getByRole('link', { name: /^Chai mug, 320 ml ?, video/ }).click();
    const first = reels(page).first();
    await expect(first.getByRole('heading', { name: 'Chai mug, 320 ml' })).toBeVisible();
    await expect(first.getByText('₹298 at your door')).toBeVisible();
    await expect(first.locator('video[controls][src$="720.mp4"]')).toBeVisible();
    await expect(first.locator('button')).toBeHidden();
    await first.getByRole('link', { name: 'See the product' }).click();
    await expect(heading(page)).toHaveText('Chai mug, 320 ml');
    await page.getByRole('link', { name: 'Watch it move' }).click();
    await expect(page).toHaveURL(MUG);
  });
});

for (const letters of ['its own letters', 'much wider letters']) {
  test(`every video fits every screen with ${letters}`, async ({ page, isMobile }) => {
    test.skip(isMobile, 'the sizes are set here');
    await open(page, '/videos');
    if (letters !== 'its own letters') await wideLetters(page);
    for (const [width, height] of [
      [320, 256],
      [320, 560],
      [360, 640],
      [414, 800],
      [640, 360],
      [641, 800],
      [820, 400],
      [821, 1100],
      [1280, 720],
      [1920, 1080],
    ]) {
      await page.setViewportSize({ width, height });
      await fitsTheScreen(page);
      const cut = await page.evaluate(() => {
        const feed = document.querySelector('.feed')!;
        const all = [...document.querySelectorAll<HTMLElement>('shop-reel')];
        return all.flatMap((r) => {
          const room = r.getBoundingClientRect();
          return [...r.querySelectorAll<HTMLElement>('.frame, .frame button, .side, .side h2, .side a, .side p')]
            .filter((e) => e.checkVisibility())
            .map((e) => ({ e, box: e.getBoundingClientRect() }))
            .filter(({ box }) => box.bottom > room.bottom + 1 || box.top < room.top - 1 || box.right > feed.clientWidth + 1)
            .map(({ e }) => `${innerWidth}x${innerHeight} ${r.querySelector('h2')!.textContent}: ${e.className || e.tagName}`);
        });
      });
      expect(cut).toEqual([]);
    }
  });
}
