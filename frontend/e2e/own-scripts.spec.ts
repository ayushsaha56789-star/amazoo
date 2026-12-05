import { ADMIN } from './admin';
import { expect, test } from './test';

/** The nonce that a Content-Security-Policy lets scripts run with. */
const nonceOf = (policy = '') => /'nonce-([^']+)'/.exec(policy)?.[1];

/** The start tags of the scripts written inside a page, not those loaded from a file or only holding data. */
const inside = (html: string) =>
  (html.match(/<script\b[^>]*>/g) ?? []).filter((tag) => !/ src=| type="application\/json"/.test(tag));

// every other test fails as well when the browser stops a script, a style or a photo of the shop itself
test('a page of the shop runs only its own scripts, with a new nonce for every answer', async ({ request }) => {
  const one = await request.get('/');
  const two = await request.get('/');
  const nonce = nonceOf(one.headers()['content-security-policy']);

  expect(nonce).toMatch(/^[\w+/]{22}==$/);
  expect(nonceOf(two.headers()['content-security-policy'])).not.toBe(nonce);
  const html = await one.text();
  expect(inside(html).length).toBeGreaterThan(1);
  for (const tag of inside(html)) {
    expect(tag).toContain(` nonce="${nonce}"`);
  }
  expect(html).not.toContain('PAGE_NONCE');
});

test('the admin runs only its own files', async ({ request }) => {
  const page = await request.get(`${ADMIN}/products`);

  expect(page.headers()['content-security-policy']).toContain("script-src 'self';");
  expect(inside(await page.text())).toEqual([]);
});
