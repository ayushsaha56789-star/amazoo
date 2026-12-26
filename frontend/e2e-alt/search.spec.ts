import type { Locator, Page } from '@playwright/test';

import { expect, heading, open, seenMoving, test, watchMovement } from './test';

const cards = 'shop-wall shop-card';

const box = (page: Page) => page.getByRole('textbox', { name: 'Search in your own words' });
const chips = (page: Page) => page.getByRole('group', { name: 'What we look for' }).getByRole('link');
const remove = (page: Page, chip: string) => page.getByRole('link', { name: `Remove ${chip}` });
const filterButton = (page: Page) => page.getByRole('button', { name: /^Filter and sort/ });
const panel = (page: Page) => page.getByRole('dialog', { name: 'Filter and sort' });
const option = (page: Page, name: string) => panel(page).getByRole('button', { name: new RegExp(`^${name}`) });
const words = (page: Page) => new URL(page.url()).searchParams.get('q');

/** The answers of the server take a while, as on a slow connection. */
async function slow(page: Page): Promise<void> {
  await page.route('**/api/shop/products?*', async (route) => {
    await new Promise((done) => setTimeout(done, 400));
    await route.continue().catch(() => undefined);
  });
}

test.describe('normal words', () => {
  test('find the product, and the card opens it in the colour that was asked for', async ({ page }) => {
    await open(page, '/');
    await box(page).pressSequentially('red kurta under 900', { delay: 20 });
    await expect(chips(page)).toHaveText(['In red', 'Kurta', 'Up to ₹900 at your door']);
    await expect(page.locator(cards)).toHaveCount(1);
    await expect(page.locator(cards)).toContainText('₹899');
    await expect(page.locator('.say')).toContainText('1 product.');
    await expect(page).toHaveTitle(/^red kurta under 900 - /);
    expect(words(page)).toBe('red kurta under 900');

    await page.locator(cards).getByRole('link').click();
    await expect(heading(page)).toHaveText('Cotton kurta');
    await expect(page.getByText('Colour: Red')).toBeVisible();
    await page.getByRole('link', { name: 'Back to the shop' }).click();
    await expect(box(page)).toHaveValue('red kurta under 900');
    await expect(page.locator(cards)).toHaveCount(1);
  });

  test('that name one size open the product in that size', async ({ page }) => {
    await open(page, '/?q=kurta+size+M');
    await page.locator(cards).getByRole('link').click();
    const m = page.getByRole('button', { name: 'M', exact: true });
    await expect(m).toHaveAttribute('aria-pressed', 'true');
    await page.reload();
    await expect(m).toHaveAttribute('aria-pressed', 'true');
  });

  test('are taken away chip by chip, and "Back" takes back the whole search', async ({ page }) => {
    await open(page, '/');
    await box(page).fill('red kurta under 900');
    await expect(chips(page)).toHaveCount(3);
    await remove(page, 'In red').click();
    await expect(chips(page)).toHaveText(['Kurta', 'Up to ₹900 at your door']);
    await expect(page.locator(cards)).toHaveCount(1);
    await remove(page, 'Kurta').click();
    await expect(chips(page)).toHaveText(['Up to ₹900 at your door']);
    await expect.poll(() => page.locator(cards).count()).toBeGreaterThan(1);
    await page.goBack();
    await expect(page).toHaveURL('/');
    await expect(box(page)).toHaveValue('');
    await expect(page.locator(cards)).toHaveCount(12);
  });

  test('are cleared with one tap', async ({ page }) => {
    await open(page, '/');
    await box(page).fill('red kurta');
    await expect(chips(page)).toHaveCount(2);
    await page.getByRole('button', { name: 'Clear the search' }).click();
    await expect(page).toHaveURL('/');
    await expect(box(page)).toHaveValue('');
    await expect(box(page)).toBeFocused();
    await expect(page.locator(cards)).toHaveCount(12);
  });

  test('stay when another department is tapped', async ({ page }) => {
    await open(page, '/c/kitchen');
    await box(page).fill('gift');
    await expect(page).toHaveURL('/c/kitchen?q=gift');
    await expect(chips(page)).toHaveText(['Good as a gift']);
    const here = await page.locator(cards).count();
    await page
      .getByRole('navigation', { name: 'Departments' })
      .getByRole('link', { name: 'All', exact: true })
      .click();
    await expect(page).toHaveURL('/?q=gift');
    await expect.poll(() => page.locator(cards).count()).toBeGreaterThan(here);
  });

  test('that were typed wrong are repaired, and the person can undo that', async ({ page }) => {
    await open(page, '/?q=stel+bottle');
    await expect(page.locator('.note')).toContainText('We read “stel” as “steel”.');
    await expect(chips(page)).toHaveText(['Steel', 'Bottle']);
    await page.getByRole('link', { name: 'Keep my spelling' }).click();
    await expect(page.locator('.note')).toContainText('We did not understand “stel”, so it was left out.');
    await expect(chips(page)).toHaveText(['Bottle']);
  });

  test('that fit nothing show what comes closest', async ({ page }) => {
    await open(page, '/?q=orange+umbrella');
    await expect(page.locator('.note')).toHaveText('Nothing matches all of that. These come closest.');
    await expect(page.locator(cards).first()).toContainText('Wide umbrella');
    await expect(page.getByText('Nothing else matches.')).toHaveCount(0);
  });

  test('that nobody understands are kept for the shop, and there is a way on', async ({ page }) => {
    await open(page, '/');
    const told = page.waitForResponse('**/api/shop/missed');
    await box(page).fill('xyzzy');
    await box(page).press('Enter');
    await expect(page.getByRole('heading', { name: 'Nothing fits that yet' })).toBeVisible();
    await expect(page.locator('.note')).toHaveText('We did not understand “xyzzy”.');
    const answer = await told;
    expect(answer.request().postDataJSON()).toEqual({ q: 'xyzzy' });
    expect(answer.status()).toBe(204);
    await page.getByRole('link', { name: 'Show everything' }).click();
    await expect(page.locator(cards)).toHaveCount(12);
    await expect(box(page)).toHaveValue('');
  });

  test('can be one of the examples', async ({ page, isMobile }) => {
    await open(page, '/');
    const example = page.getByRole('group', { name: 'Examples' }).getByRole('link').first();
    const text = await example.innerText();
    await example.click();
    await expect(box(page)).toHaveValue(text);
    await expect.poll(() => chips(page).count()).toBeGreaterThan(1);
    if (!isMobile) return;
    // the answer is on the screen, not below it
    await expect.poll(async () => (await box(page).boundingBox())?.y ?? 999).toBeLessThan(90);
    await expect(page.locator(cards).first()).toBeInViewport({ ratio: 0.8 });
  });

  test('stay on the page when one of their links opens in a new tab, with a key held down', async ({
    page,
    isMobile,
  }) => {
    test.skip(isMobile, 'a phone has no key to hold down');
    // Ctrl, or ⌘ on a Mac: the browser opens the link in a tab of its own, and nothing happens here
    const inTab = async (link: Locator): Promise<void> => {
      const href = await link.evaluate((a) => (a as HTMLAnchorElement).href);
      const [tab] = await Promise.all([
        page.context().waitForEvent('page'),
        link.click({ modifiers: ['ControlOrMeta'] }),
      ]);
      await expect(tab).toHaveURL(href);
      await tab.close();
    };
    await open(page, '/?q=stel+bottle');
    await inTab(page.getByRole('link', { name: 'Keep my spelling' }));
    await inTab(remove(page, 'Steel'));
    await expect(page).toHaveURL('/?q=stel%20bottle');
    await expect(chips(page)).toHaveText(['Steel', 'Bottle']);
    await open(page, '/');
    await inTab(page.getByRole('group', { name: 'Examples' }).getByRole('link').first());
    await expect(page).toHaveURL('/');
    await expect(box(page)).toHaveValue('');
  });

  test('that were typed before the page was ready are not lost', async ({ page }) => {
    await page.route('**/*.js', async (route) => {
      await new Promise((done) => setTimeout(done, 400));
      await route.continue().catch(() => undefined);
    });
    await page.goto('/', { waitUntil: 'commit' });
    await box(page).pressSequentially('red kurta');
    await expect(chips(page)).toHaveText(['In red', 'Kurta']);
    await expect(box(page)).toHaveValue('red kurta');
  });

  test('can have a long answer, and all of it is still there after "Back"', async ({ page }) => {
    await open(page, '/');
    // the samples are too few for a second page, so a page has 3 of them here
    await page.route('**/api/shop/products?*', async (route) => {
      const asked = new URL(route.request().url());
      const second = asked.searchParams.get('page') === '1';
      asked.searchParams.delete('page');
      const all = await (await route.fetch({ url: asked.href })).json();
      const cards = second ? all.cards.slice(3) : all.cards.slice(0, 3);
      await route.fulfill({ json: { ...all, cards, more: !second } });
    });
    await box(page).fill('gift for my mother under 1000');
    await expect(page.locator(cards)).toHaveCount(3);
    await page.getByRole('button', { name: 'Show more' }).click();
    await expect(page.locator(cards)).toHaveCount(5);
    await expect(page.locator(cards).nth(3).getByRole('link')).toBeFocused();
    await expect(page.getByText('Nothing else matches. Remove a chip to see more.')).toBeVisible();
    await page.locator(cards, { hasText: 'Cotton kurta' }).getByRole('link').click();
    await expect(heading(page)).toHaveText('Cotton kurta');
    await page.goBack();
    await expect(page.locator(cards)).toHaveCount(5);
  });
});

test.describe('the panel', () => {
  test('filters and sorts at once, and gives the keyboard back', async ({ page }) => {
    await open(page, '/');
    await filterButton(page).click();
    await option(page, 'Red').click();
    await expect(option(page, 'Red')).toHaveAttribute('aria-pressed', 'true');
    await expect(option(page, 'Show 5 products')).toBeVisible();
    await option(page, 'Lowest price').click();
    await expect(page).toHaveURL('/?with=colour:red&sort=price');
    await option(page, 'Show 5 products').click();
    await expect(panel(page)).toBeHidden();
    await expect(filterButton(page)).toBeFocused();
    await expect(filterButton(page)).toHaveAccessibleName('Filter and sort 1 picked');
    await expect(page.getByText('Picked:')).toBeVisible();
    await expect(chips(page)).toHaveText(['In red']);
    await expect(page.locator('.say')).toContainText('5 products, lowest price first.');
    const texts = await page.locator(`${cards} .pr`).allInnerTexts();
    const prices = texts.map((t) => Number(t.replace(/,/g, '').match(/\d+/)?.[0]));
    expect(prices).toEqual([...prices].sort((a, b) => a - b));

    await filterButton(page).click();
    await option(page, 'Clear').click();
    await expect(page).toHaveURL('/');
    await expect(option(page, 'Show 12 products')).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(panel(page)).toBeHidden();
  });

  test('filters and sorts by the country of origin', async ({ page }) => {
    await open(page, '/');
    await filterButton(page).click();
    const origin = panel(page).getByRole('group', { name: 'Country of origin' });
    await origin.getByRole('button', { name: /^Made in India/ }).click();
    await expect(page).toHaveURL('/?with=origin:india');
    const order = panel(page).getByRole('group', { name: 'Sort by' });
    await order.getByRole('button', { name: 'Country of origin' }).click();
    await expect(page).toHaveURL('/?with=origin:india&sort=origin');
    await option(page, 'Show 12 products').click();
    await expect(page.locator('.say')).toContainText('12 products, by country of origin.');
  });

  test('knows what was typed', async ({ page }) => {
    await open(page, '/?q=red+kurta');
    await filterButton(page).click();
    await expect(option(page, 'Red')).toHaveAttribute('aria-pressed', 'true');
    await option(page, 'Red').click();
    await expect(option(page, 'Red')).toHaveAttribute('aria-pressed', 'false');
    await expect(page).toHaveURL('/?q=red%20kurta&without=colour:red');
    await option(page, 'Red').click();
    await expect(page).toHaveURL('/?q=red%20kurta');
  });

  test('does not lose quick taps on a slow connection', async ({ page }) => {
    await open(page, '/');
    await slow(page);
    await filterButton(page).click();
    for (const colour of ['Red', 'Blue', 'Green']) {
      await option(page, colour).click();
      await expect(option(page, colour)).toHaveAttribute('aria-pressed', 'true');
    }
    await expect(page).toHaveURL('/?with=colour:red&with=colour:blue&with=colour:green');
    await expect(chips(page)).toHaveCount(3);
  });
});

test.describe('with scripts off', () => {
  test.use({ javaScriptEnabled: false });

  test('the search and its chips work', async ({ page }) => {
    await page.goto('/c/wear');
    await box(page).fill('red kurta');
    await box(page).press('Enter');
    await expect(page).toHaveURL('/c/wear?q=red+kurta');
    await expect(page.locator(cards)).toHaveCount(1);
    await remove(page, 'In red').click();
    await expect(chips(page)).toHaveText(['Kurta']);
    await page.goto('/');
    await page.getByRole('group', { name: 'Examples' }).getByRole('link').first().click();
    await expect.poll(() => chips(page).count()).toBeGreaterThan(1);
  });
});

test('the header leads to the search box', async ({ page }) => {
  // called what it is, then the words it shows on a wide screen (app.ts)
  const link = page.getByRole('link', { name: 'Search, Say it in your own words', exact: true });
  await open(page, '/');
  await expect(link).toBeHidden();
  await page.locator(cards).last().scrollIntoViewIfNeeded();
  await expect(link).toBeVisible();
  await link.click();
  await expect(box(page)).toBeFocused();
  expect(await page.evaluate(() => scrollY)).toBe(0);

  await open(page, '/p/cotton-kurta');
  await link.click();
  await expect(page).toHaveURL('/');
  await expect(box(page)).toBeFocused();
});

test.describe('speaking', () => {
  type Heard = Window & {
    ear: { onresult(e: object): void; onerror(e: object): void; onend(): void };
  };

  /** A browser that hears what the test says. */
  const ear = () => {
    class Ear {
      onend?: () => void;
      start() {
        Object.assign(window, { ear: this });
      }
      stop() {
        this.onend?.();
      }
      abort() {
        this.onend?.();
      }
    }
    Object.assign(window, { SpeechRecognition: Ear });
  };
  const hear = (page: Page, said: string) =>
    page.evaluate((t) => (window as unknown as Heard).ear.onresult({ results: [[{ transcript: t }]] }), said);
  const fail = (page: Page, error: string) =>
    page.evaluate((e) => (window as unknown as Heard).ear.onerror({ error: e }), error);
  const end = (page: Page) => page.evaluate(() => (window as unknown as Heard).ear.onend());
  const speak = (page: Page) => page.getByRole('button', { name: 'Speak instead of typing' });
  const stop = (page: Page) => page.getByRole('button', { name: 'Stop listening' });

  test('is explained first, and the words are seen before anything is searched', async ({ page }) => {
    await page.addInitScript(ear);
    await open(page, '/');
    await speak(page).click();
    await expect(page.getByText('it may send the sound to the company that makes the browser')).toBeVisible();
    await page.getByRole('button', { name: 'Speak', exact: true }).click();
    await expect(stop(page)).toBeFocused();
    await expect(box(page)).toHaveAttribute('placeholder', 'Listening. Say what you need.');
    await hear(page, 'red');
    await hear(page, 'red kurta under 900');
    await expect(box(page)).toHaveValue('red kurta under 900');
    await page.waitForTimeout(400);
    await expect(page).toHaveURL('/');
    await end(page);
    await expect(chips(page)).toHaveText(['In red', 'Kurta', 'Up to ₹900 at your door']);

    await speak(page).click();
    await hear(page, 'umbrella');
    await stop(page).click();
    await expect(chips(page)).toHaveText(['Umbrella']);
  });

  test('can be refused', async ({ page }) => {
    await page.addInitScript(ear);
    await open(page, '/');
    await speak(page).click();
    await page.getByRole('button', { name: 'Type instead' }).click();
    await expect(box(page)).toBeFocused();
    expect(await page.evaluate(() => 'ear' in window)).toBe(false);
  });

  test('that does not work says so and keeps what was typed', async ({ page }) => {
    await page.addInitScript(ear);
    await page.addInitScript(() => localStorage.setItem('speech-explained', '1'));
    await open(page, '/?q=steel+bottle');
    await speak(page).click();
    await fail(page, 'not-allowed');
    await end(page);
    await expect(page.getByText('The microphone is switched off for this website.')).toBeVisible();
    await expect(box(page)).toHaveValue('steel bottle');
    await speak(page).click();
    await end(page);
    await expect(page.getByText('We did not hear anything. Try again, or type.')).toBeVisible();
    await expect(box(page)).toHaveValue('steel bottle');
  });

  test('is not offered by a browser that cannot do it', async ({ page }) => {
    await page.addInitScript(() => Object.assign(window, { SpeechRecognition: null, webkitSpeechRecognition: null }));
    await open(page, '/');
    await expect(box(page)).toBeVisible();
    await expect(speak(page)).toHaveCount(0);
  });
});

test.describe('for people who want no movement', () => {
  test.use({ contextOptions: { reducedMotion: 'reduce' } });

  test('the goods change at once', async ({ page }) => {
    await open(page, '/');
    await watchMovement(page);
    await box(page).fill('red kurta');
    await box(page).press('Enter');
    await expect(page.locator(cards)).toHaveCount(1);
    await filterButton(page).click();
    await option(page, 'Red').click();
    await page.waitForTimeout(300);
    expect(await seenMoving(page)).toEqual([]);
  });
});

test.describe('when the shop cannot be reached', () => {
  test.use({ expected: /ERR_FAILED|Failed to fetch/ });

  test('the words stay in the box and can be sent again', async ({ page }) => {
    await open(page, '/');
    await page.route('**/api/**', (route) => route.abort());
    await box(page).fill('red kurta');
    await expect(page.getByText('We cannot reach the shop. Check your connection and try again.')).toBeVisible();
    await expect(box(page)).toHaveValue('red kurta');
    await page.unroute('**/api/**');
    await box(page).press('Enter');
    await expect(chips(page)).toHaveText(['In red', 'Kurta']);
  });
});
