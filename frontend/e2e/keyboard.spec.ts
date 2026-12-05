import type { Locator, Page } from '@playwright/test';

import { box, cartTab, confirming, inbox, MUG, newNumber, placeOrder, restock } from './buying';
import { expect, heading, open, test } from './test';

/**
 * Some people shop with a keyboard alone: Tab and Shift+Tab move from one thing to the next, Enter presses it. At every
 * stop they must see where they are, and nothing may cover it.
 */

/**
 * What is wrong with the way the focus shows: nothing has it, it shows no ring, or something covers it. The ring may
 * also be on a layer of its own that covers more, such as the whole card of a product around its link, or around
 * what holds it, such as the frame of the search box around the box one types in.
 */
const focusProblem = (page: Page) =>
  page.evaluate(async () => {
    const e = document.activeElement;
    if (!(e instanceof HTMLElement) || e === document.body) return 'nothing has the focus';
    const label = e instanceof HTMLInputElement ? e.labels?.[0]?.textContent : undefined;
    const words = (e.getAttribute('aria-label') ?? label ?? e.textContent ?? '')
      .trim()
      .slice(0, 40);
    const name = `${e.tagName.toLowerCase()} "${words}"`;
    const outlined = (x: Element, layer?: string) => {
      const look = getComputedStyle(x, layer);
      return look.outlineStyle !== 'none' && parseFloat(look.outlineWidth) > 0;
    };
    let ring =
      outlined(e) ||
      outlined(e, '::after') ||
      outlined(e, '::before') ||
      getComputedStyle(e).boxShadow !== 'none';
    for (
      let around = e.parentElement, up = 0;
      !ring && around && up < 3;
      around = around.parentElement, up++
    ) {
      ring = outlined(around);
    }
    if (!e.matches(':focus-visible') || !ring) return `${name} does not show that it has the focus`;
    // it comes into sight within a moment: while the shop changes from one page to the next, the browser shows a
    // picture of the two over everything, and a panel that closes fades away over the page
    const until = Date.now() + 2000;
    for (;;) {
      const r = e.getBoundingClientRect();
      const tops = [
        [r.left + r.width / 2, r.top + r.height / 2],
        [r.left + 2, r.top + 2],
        [r.right - 2, r.bottom - 2],
      ].map(([x, y]) => document.elementFromPoint(x, y));
      if (tops.some((top) => top !== null && e.contains(top))) return '';
      if (Date.now() >= until) {
        const top = tops[0];
        const what = top
          ? `${top.tagName.toLowerCase()}${[...top.classList].map((c) => `.${c}`).join('')}`
          : 'nothing';
        return `${name} is covered, or off the screen: ${what} is on top`;
      }
      await new Promise((done) => setTimeout(done, 50));
    }
  });

/** Presses Tab, or Shift+Tab going back, until the target has the focus, and looks at every stop on the way. */
async function tabTo(page: Page, target: Locator, back = false): Promise<void> {
  for (let stop = 0; stop < 80; stop++) {
    if (await target.evaluate((e) => e === document.activeElement)) return;
    await page.keyboard.press(back ? 'Shift+Tab' : 'Tab');
    expect(await focusProblem(page)).toBe('');
  }
  throw new Error(`80 presses of Tab did not reach ${target}`);
}

test('a keyboard alone finds a thing, orders it and confirms the order', async ({
  page,
  browser,
  isMobile,
}) => {
  test.skip(isMobile, 'a phone has no Tab key');
  const number = newNumber();
  await open(page, '/');

  // the first press of Tab offers to skip the header and the menu
  await page.keyboard.press('Tab');
  await expect(page.getByRole('button', { name: 'Skip to the page' })).toBeFocused();
  expect(await focusProblem(page)).toBe('');
  await page.keyboard.press('Enter');
  await expect(page.getByRole('main')).toBeFocused();

  const saved = page.waitForResponse(
    (r) => r.url().includes('/api/shop/cart/') && r.request().method() === 'PUT' && r.ok(),
  );
  await tabTo(page, page.getByRole('button', { name: `Add ${MUG} to the cart` }));
  await page.keyboard.press('Enter');
  const mug = Number(new URL((await saved).url()).pathname.split('/').pop());
  try {
    // the + became "− 1 +", and the focus is on its + now
    const pill = page.getByRole('group', { name: `${MUG} in the cart` });
    await expect(pill.getByRole('button', { name: 'One more' })).toBeFocused();

    // back up to the cart in the header: it opens over the page, and Escape closes it again
    await tabTo(page, cartTab(page), true);
    await page.keyboard.press('Enter');
    const cart = page.getByRole('dialog', { name: 'Cart' });
    await expect(cart).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(cart).toBeHidden();
    await expect(cartTab(page)).toBeFocused();
    await page.keyboard.press('Enter');
    await expect(cart).toBeVisible();
    await tabTo(page, cart.getByRole('button', { name: 'Go to checkout' }));
    await page.keyboard.press('Enter');

    await expect(heading(page)).toHaveText('Checkout');
    await tabTo(page, box(page, 'PIN code'));
    await page.keyboard.type('560001');
    await expect(box(page, 'Town or city')).toHaveValue('Bengaluru');
    await tabTo(page, box(page, 'Full name'));
    await page.keyboard.type('Asha Rao');
    await tabTo(page, box(page, 'House or flat, and building'));
    await page.keyboard.type('Flat 12, Lake View Apartments');
    await tabTo(page, box(page, 'Mobile number'));
    await page.keyboard.type(number);
    await tabTo(page, placeOrder(page));
    await page.keyboard.press('Enter');

    // the box for the code has the focus already: the code is typed, and Enter confirms
    await expect(confirming(page)).toBeVisible();
    await expect(box(page, 'The code from the text')).toBeFocused();
    await expect(inbox(page)).toContainText(/\b\d{6}\b/);
    const code = /\b\d{6}\b/.exec((await inbox(page).textContent()) ?? '')![0];
    await page.keyboard.type(code);
    await page.keyboard.press('Enter');

    await expect(heading(page)).toHaveText('Thank you');
    await expect(heading(page)).toBeFocused();
  } finally {
    await restock(browser, mug);
  }
});
