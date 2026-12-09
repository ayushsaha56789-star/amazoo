import type { BrowserContext, Page } from '@playwright/test';

import { HI } from '../projects/shop/src/app/words/hi';
import { expect, heading, open, test, usableByEverybody } from './test';

/** Sentences of the frame around every page, which a page in Hindi never shows in English. */
const ENGLISH = [
  'Help and contact',
  'Delivery and returns',
  'Terms of use',
  'How we sort search results',
  'Get the app',
] as const;

/** The cookie the shop keeps the language in, as the browser has it. */
async function languageCookie(context: BrowserContext) {
  return (await context.cookies()).find((c) => c.name === 'lang');
}

/** Writes down every English sentence of the frame that shows on the page at any moment, from before the first paint. */
async function watchEnglish(page: Page): Promise<void> {
  await page.addInitScript((english: readonly string[]) => {
    const seen: string[] = ((window as unknown as { english: string[] }).english = []);
    const look = (text: string | null) => {
      for (const sentence of english)
        if (text?.includes(sentence) && !seen.includes(sentence)) seen.push(sentence);
    };
    new MutationObserver((changes) => {
      for (const change of changes) {
        if (change.type === 'characterData') look(change.target.textContent);
        for (const node of change.addedNodes) look(node.textContent);
      }
    }).observe(document, { childList: true, subtree: true, characterData: true });
    document.addEventListener('DOMContentLoaded', () => look(document.body.textContent));
  }, ENGLISH);
}

const englishSeen = (page: Page) =>
  page.evaluate(() => (window as unknown as { english: string[] }).english);

test('the shop speaks Hindi once it is chosen, from the first paint on, and after a reload too', async ({
  page,
  context,
}) => {
  await open(page, '/');
  const footer = page.getByRole('contentinfo');
  const languages = footer.getByRole('group', { name: 'Language' });
  await expect(languages.getByRole('button', { name: 'English' })).toHaveAttribute(
    'aria-pressed',
    'true',
  );
  await expect(languages.getByRole('button', { name: 'हिंदी' })).toHaveAttribute('lang', 'hi');
  await expect(languages.getByRole('button', { name: 'English' })).toHaveAttribute('lang', 'en');

  await watchEnglish(page);
  await Promise.all([
    page.waitForEvent('load'),
    languages.getByRole('button', { name: 'हिंदी' }).click(),
  ]);
  await page.waitForLoadState('networkidle');
  await expect(page.locator('html')).toHaveAttribute('lang', 'hi-IN');
  await expect(footer.getByRole('link', { name: HI['Help and contact'] })).toBeVisible();
  await expect(
    footer.getByRole('group', { name: HI['Language'] }).getByRole('button', { name: 'हिंदी' }),
  ).toHaveAttribute('aria-pressed', 'true');
  expect(await englishSeen(page)).toEqual([]);

  // kept for a year, for the whole shop, and never sent to other sites
  const cookie = await languageCookie(context);
  expect(cookie).toMatchObject({ value: 'hi', path: '/', sameSite: 'Lax' });
  const days = (cookie!.expires - Date.now() / 1000) / 86_400;
  expect(days).toBeGreaterThan(364);
  expect(days).toBeLessThan(366);

  // the server makes the page in Hindi, so nothing shows in English before the browser takes it over
  const html = await (await page.request.get('/help')).text();
  expect(html).toContain('<html lang="hi-IN"');
  expect(html).toContain(HI['Help and contact']);
  for (const sentence of ENGLISH) expect(html).not.toContain(`>${sentence}<`);

  await page.reload({ waitUntil: 'networkidle' });
  await expect(page.locator('html')).toHaveAttribute('lang', 'hi-IN');
  await expect(footer.getByRole('link', { name: HI['Delivery and returns'] })).toBeVisible();
  expect(await englishSeen(page)).toEqual([]);
  // the menu, at the top on a laptop and at the bottom on a phone, names every place in Hindi
  await expect(page.getByRole('navigation', { name: HI['Main'] }).getByRole('link')).toContainText([
    HI['Shop'],
    HI['Videos'],
    HI['Wishlist'],
    HI['Orders'],
    HI['Cart'],
  ]);
  await usableByEverybody(page);
});

test('a page in Hindi has its title and its description in Hindi', async ({
  page,
  context,
  baseURL,
}) => {
  await context.addCookies([{ name: 'lang', value: 'hi', url: baseURL! }]);
  await open(page, '/help');
  await expect(heading(page)).toHaveText(HI['Help and contact']);
  await expect(page).toHaveTitle(new RegExp(`^${HI['Help and contact']} - `));
  await expect(page.locator('meta[name="description"]')).toHaveAttribute(
    'content',
    HI['Prices include tax and delivery. No adverts. Pay when it arrives.'],
  );
});

test('how we sort is in Hindi too, with the names the shop gives its orders', async ({
  page,
  context,
  baseURL,
}) => {
  await context.addCookies([{ name: 'lang', value: 'hi', url: baseURL! }]);
  await open(page, '/how-we-sort');
  await expect(heading(page)).toHaveText(HI['How we sort search results']);
  await expect(page).toHaveTitle(new RegExp(`^${HI['How we sort search results']} - `));
  const rules = page.getByRole('region', { name: HI['Best match'] }).getByRole('listitem');
  await expect(rules.first()).toHaveText(
    HI['What you can buy now comes first. Sold-out things come last, in every order.'],
  );
  const others = page.getByRole('region', { name: HI['Other orders'] });
  await expect(others).toContainText(`“${HI['Filter and sort']}” में`);
  await expect(others.getByRole('term')).toHaveText([
    HI['Lowest price'],
    HI['Fastest delivery'],
    HI['Country of origin'],
  ]);
  const picks = page
    .getByRole('region', { name: HI['Next to a product and your cart'] })
    .getByRole('listitem');
  await expect(picks.first()).toContainText(`“${HI['Goes well with this']}”`);
  await expect(picks.first()).toContainText(`“${HI['Goes well with what is in your cart']}”`);
});

test.describe('when something is missing', () => {
  test.use({ expected: /404/ });

  test('a page that is not there says so in Hindi', async ({ page, context, baseURL }) => {
    await context.addCookies([{ name: 'lang', value: 'hi', url: baseURL! }]);
    const answer = await page.goto('/no/such/page');
    expect(answer?.status()).toBe(404);
    await expect(heading(page)).toHaveText(HI['This page is not here']);
    await expect(page).toHaveTitle(new RegExp(`^${HI['Not found']} - `));
    await expect(page.getByRole('link', { name: HI['Go to the shop'] })).toBeVisible();
  });
});

test('English comes back at a press, and a cookie that does not say Hindi is English', async ({
  page,
  context,
  baseURL,
}) => {
  await context.addCookies([{ name: 'lang', value: 'hi', url: baseURL! }]);
  await open(page, '/');
  const languages = page.getByRole('contentinfo').getByRole('group', { name: HI['Language'] });
  await Promise.all([
    page.waitForEvent('load'),
    languages.getByRole('button', { name: 'English' }).click(),
  ]);
  await page.waitForLoadState('networkidle');
  await expect(page.locator('html')).toHaveAttribute('lang', 'en-IN');
  await expect(
    page.getByRole('contentinfo').getByRole('link', { name: 'Help and contact' }),
  ).toBeVisible();
  expect((await languageCookie(context))?.value).toBe('en');

  // only "hi" is Hindi: anything else, such as another language or a longer word, is English
  for (const value of ['fr', 'hi-IN', 'HI', 'hindi']) {
    await context.addCookies([{ name: 'lang', value, url: baseURL! }]);
    const html = await (await page.request.get('/')).text();
    expect(html, value).toContain('<html lang="en-IN"');
    expect(html, value).toContain('Help and contact');
  }
});
