import { randomUUID } from 'node:crypto';

import type { Browser, Page, TestInfo } from '@playwright/test';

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

const MUG = 'Chai mug, 320 ml';
const UMBRELLA = 'wide-umbrella-one-hand-open';
/** How many of every colour the sample shop has. The tests that sell some put the stock back. */
const SAMPLE_LEFT = 25;

const cartTab = (page: Page) => page.getByRole('link', { name: /^Cart(,|$)/ });
const yours = (page: Page) => page.getByRole('complementary', { name: 'Your order' });
const placeOrder = (page: Page) => yours(page).getByRole('button', { name: 'Place order' });
const box = (page: Page, name: string) => page.getByRole('textbox', { name, exact: true });
const stateBox = (page: Page) => page.getByRole('combobox', { name: 'State' });
const confirming = (page: Page) => page.getByRole('heading', { name: 'Confirm your order' });
/** Until the shop really sends texts, the checkout shows them here. */
const inbox = (page: Page) => page.getByRole('complementary', { name: 'Test inbox' });
const useCode = (page: Page) => inbox(page).getByRole('button', { name: 'Use this code' });

/** A number of its own for every shopper, so that the waits between the codes of one number do not meet. */
const newNumber = () => `9${String(Math.floor(Math.random() * 1e9)).padStart(9, '0')}`;
/** A number as the shop shows it. */
const shown = (number: string) => `+91 ${number.slice(0, 5)} ${number.slice(5)}`;
/** The phone and the laptop run at the same time; each takes a colour of its own when a test counts the stock. */
const own = (info: TestInfo, phone: string, laptop: string) => (info.project.name.startsWith('phone') ? phone : laptop);

/** A guest puts the mug in the cart with the + on the home page. Says which size or colour it was. */
async function addMug(page: Page): Promise<number> {
  await open(page, '/');
  const saved = page.waitForResponse(
    (r) => r.url().includes('/api/shop/cart/') && r.request().method() === 'PUT' && r.ok(),
  );
  await page.getByRole('button', { name: `Add ${MUG} to the cart` }).click();
  return Number(new URL((await saved).url()).pathname.split('/').pop());
}

/** Puts a size or colour in the cart the way the shop does, for one that has no + of its own on the home page. */
async function putInCart(page: Page, variant: number, quantity: number): Promise<void> {
  const answer = await page.request.put(`/api/shop/cart/${variant}`, { data: { quantity, key: randomUUID() } });
  expect(answer.ok(), await answer.text()).toBe(true);
}

/** Where the parcel goes, and the number for the code. */
async function fillIn(page: Page, number: string): Promise<void> {
  await box(page, 'PIN code').fill('560001');
  // the town and the state come with the PIN code
  await expect(box(page, 'Town or city')).toHaveValue('Bengaluru');
  await expect(stateBox(page)).toHaveValue('Karnataka');
  await box(page, 'Full name').fill('Asha Rao');
  await box(page, 'House or flat, and building').fill('Flat 12, Lake View Apartments');
  await box(page, 'Mobile number').fill(number);
}

interface StockRow {
  variant: number;
  colour: string;
  left: number;
}

/** The stock page of the admin website, as the sample owner, in a browser of its own. */
async function stockDesk(browser: Browser) {
  const context = await browser.newContext();
  const page = await context.newPage();
  await asSampleOwner(page);
  const rows = async (q: string): Promise<StockRow[]> => {
    const answer = await page.request.get(`${ADMIN}/api/admin/stock?${new URLSearchParams({ q })}`);
    expect(answer.ok(), await answer.text()).toBe(true);
    return (await answer.json()).rows;
  };
  return {
    rows,
    async find(q: string, colour: string): Promise<StockRow> {
      const row = (await rows(q)).find((r) => r.colour === colour);
      expect(row, `${q} in ${colour}`).toBeTruthy();
      return row!;
    },
    async left(variant: number, q: string): Promise<number | undefined> {
      return (await rows(q)).find((r) => r.variant === variant)?.left;
    },
    async set(variant: number, left: number): Promise<void> {
      await rows('');
      const key = (await context.cookies(ADMIN)).find((c) => c.name === 'XSRF-TOKEN')?.value ?? '';
      const answer = await page.request.put(`${ADMIN}/api/admin/stock/${variant}`, {
        headers: { 'x-xsrf-token': decodeURIComponent(key) },
        data: { left },
      });
      expect(answer.ok(), await answer.text()).toBe(true);
    },
    close: () => context.close(),
  };
}

/** Puts back what a test sold, so that the next run finds the sample shop as it was. */
async function restock(browser: Browser, variant: number): Promise<void> {
  const desk = await stockDesk(browser);
  try {
    await desk.set(variant, SAMPLE_LEFT);
  } finally {
    await desk.close();
  }
}

test('a guest orders with cash on delivery, and confirms with the code from a text', async ({ page, browser }) => {
  const number = newNumber();
  const mug = await addMug(page);
  try {
    await open(page, '/checkout');
    await expect(heading(page)).toHaveText('Checkout');
    await expect(yours(page)).toContainText(/Items \(1\)\s*₹249/);
    await expect(yours(page)).toContainText(/To pay in cash\s*₹298/);

    await fillIn(page, number);
    await expect(page.getByText(/^Arrives .+ in Bengaluru$/)).toBeVisible();
    await expect(page.getByText('Pay ₹298 in cash when the parcel comes. Nothing is paid now.')).toBeVisible();
    await usableByEverybody(page);
    await bigEnoughToPress(page);
    await fitsTheScreen(page);

    await placeOrder(page).click();
    await expect(confirming(page)).toBeVisible();
    await expect(page.getByText(shown(number), { exact: true })).toBeVisible();
    // the things wait for the shopper while the code comes
    await expect(page.getByText(/^We keep your things for you for (14:[0-5]\d|15:00) more\.$/)).toBeVisible();
    await expect(box(page, 'The code from the text')).toBeFocused();
    await expect(useCode(page)).toBeVisible();
    await usableByEverybody(page);
    await bigEnoughToPress(page);
    await fitsTheScreen(page);

    await useCode(page).click();
    await expect(heading(page)).toHaveText('Thank you');
    await expect(heading(page)).toBeFocused();
    await expect(page.getByText(/^Order number \d{3}-\d{3}-\d{3,}$/)).toBeVisible();
    await expect(page.locator('address')).toContainText('Asha Rao');
    await expect(page.locator('address')).toContainText('Bengaluru, Karnataka 560001');
    // the same amount as in the cart and at the checkout
    await expect(page.getByText('Pay ₹298 in cash when the parcel comes.', { exact: true })).toBeVisible();
    await expect(cartTab(page)).toHaveAccessibleName('Cart');
    await usableByEverybody(page);
    await wideLetters(page);
    await stillness(page);
    await fitsTheScreen(page);
  } finally {
    await restock(browser, mug);
  }
});

test.describe('when something is missing or wrong', () => {
  test.use({ expected: /\b422\b/ });

  test('every box says what it needs, and what was typed stays', async ({ page }) => {
    await addMug(page);
    await open(page, '/checkout');
    await expect(yours(page)).toContainText(/To pay in cash\s*₹298/);

    // nothing typed: each box says what it needs, and the first one is ready for typing
    await placeOrder(page).click();
    await expect(box(page, 'PIN code')).toBeFocused();
    for (const said of [
      'A PIN code has 6 digits.',
      'Please write the name of the person who takes the parcel.',
      'Please write the house or flat, and the building.',
      'Please write the town or city.',
      'Please choose the state.',
      'Type a 10-digit mobile number, such as 98765 43210.',
    ]) {
      await expect(page.getByText(said, { exact: true })).toBeVisible();
    }
    await expect(box(page, 'Full name')).toHaveAttribute('aria-invalid', 'true');
    await expect(box(page, 'Full name')).toHaveAccessibleDescription(
      'Please write the name of the person who takes the parcel.',
    );
    await usableByEverybody(page);
    await fitsTheScreen(page);

    // typing takes the word away
    await box(page, 'Full name').fill('Asha Rao');
    await expect(page.getByText('Please write the name of the person who takes the parcel.')).toBeHidden();

    // a PIN code the shop does not deliver to yet: the cart stays as it is
    await box(page, 'PIN code').fill('411001');
    await expect(page.getByText('We do not deliver to 411001 yet.')).toBeVisible();
    await expect(yours(page)).toContainText(/To pay in cash\s*₹298/);

    // a reload keeps what was typed
    await page.reload({ waitUntil: 'networkidle' });
    await expect(box(page, 'Full name')).toHaveValue('Asha Rao');
    await expect(box(page, 'PIN code')).toHaveValue('411001');
    await expect(page.getByText('We do not deliver to 411001 yet.')).toBeVisible();

    // another PIN code: the town and the state come with it
    await box(page, 'PIN code').fill('560001');
    await expect(page.getByText('We do not deliver to 411001 yet.')).toBeHidden();
    await expect(page.getByText(/^Arrives .+ in Bengaluru$/)).toBeVisible();
    await expect(box(page, 'Town or city')).toHaveValue('Bengaluru');
    await expect(stateBox(page)).toHaveValue('Karnataka');
    await expect(box(page, 'Full name')).toHaveValue('Asha Rao');
  });

  test('of two shoppers for the last one, one gets it and the other is told at once', async ({
    page,
    browser,
  }, info) => {
    const desk = await stockDesk(browser);
    const last = await desk.find(UMBRELLA, own(info, 'Red', 'Blue'));
    await desk.set(last.variant, 1);
    const elsewhere = await browser.newContext();
    try {
      const first = await elsewhere.newPage();
      // both have the last one in the cart, and both are at the checkout
      for (const shopper of [first, page]) {
        await open(shopper, '/');
        await putInCart(shopper, last.variant, 1);
        await open(shopper, '/checkout');
        await expect(yours(shopper)).toContainText(/To pay in cash\s*₹599/);
        await fillIn(shopper, newNumber());
      }

      await placeOrder(first).click();
      await expect(confirming(first)).toBeVisible();

      await placeOrder(page).click();
      await expect(
        yours(page).getByText(/^Someone was quicker: .+ has just sold out\. Please look at your cart again\.$/),
      ).toBeVisible();
      await expect(yours(page).getByText('Sold out since you put it in. It is not counted.')).toBeVisible();
      await expect(placeOrder(page)).toBeDisabled();
      await expect(confirming(page)).toBeHidden();
      await usableByEverybody(page);

      // the first one confirms, and the umbrella is theirs
      await useCode(first).click();
      await expect(heading(first)).toHaveText('Thank you');
    } finally {
      await elsewhere.close();
      await desk.set(last.variant, SAMPLE_LEFT);
      await desk.close();
    }
  });
});

test('a double tap places one order, with one text', async ({ page, browser }) => {
  const number = newNumber();
  const mug = await addMug(page);
  const sent: string[] = [];
  page.on('request', (r) => {
    if (r.method() === 'POST' && new URL(r.url()).pathname === '/api/shop/orders') sent.push(r.postData() ?? '');
  });
  try {
    await open(page, '/checkout');
    await fillIn(page, number);
    const placed = page.waitForResponse(
      (r) => new URL(r.url()).pathname === '/api/shop/orders' && r.request().method() === 'POST',
    );
    await placeOrder(page).dblclick();
    const order = (await (await placed).json()) as { number: string; status: string };
    expect(order.status).toBe('WAITING');
    await expect(confirming(page)).toBeVisible();
    expect(sent).toHaveLength(1);

    // the same press once more, as after a lost connection, is the same order and texts nothing new
    const again = await page.request.post('/api/shop/orders', { data: JSON.parse(sent[0]) });
    expect(again.ok(), await again.text()).toBe(true);
    expect((await again.json()).number).toBe(order.number);
    const inboxed = await page.request.get(`/api/shop/test-inbox?${new URLSearchParams({ phone: number })}`);
    const texts = ((await inboxed.json()) as { texts: { body: string }[] }).texts;
    expect(texts.filter((t) => /code to confirm your order/.test(t.body))).toHaveLength(1);

    await useCode(page).click();
    await expect(heading(page)).toHaveText('Thank you');
    await expect(page.getByText(`Order number ${order.number}`, { exact: true })).toBeVisible();
  } finally {
    await restock(browser, mug);
  }
});

test('the things wait 15 minutes for the code, and then the order can be placed again', async ({
  page,
  browser,
}, info) => {
  const desk = await stockDesk(browser);
  const mug = await desk.find('chai-mug', own(info, 'Green', 'Blue'));
  await desk.set(mug.variant, SAMPLE_LEFT);
  try {
    await page.clock.install();
    await open(page, '/');
    await putInCart(page, mug.variant, 2);
    await open(page, '/checkout');
    await fillIn(page, newNumber());
    await placeOrder(page).click();
    await expect(page.getByText(/^We keep your things for you for (14:[0-5]\d|15:00) more\.$/)).toBeVisible();
    // nobody else can buy the two mugs meanwhile
    expect(await desk.left(mug.variant, 'chai-mug')).toBe(SAMPLE_LEFT - 2);

    // a quarter of an hour later
    await page.clock.fastForward('15:01');
    await expect(page.getByText('The 15 minutes are over. Please place the order again.')).toBeVisible();
    await expect(box(page, 'The code from the text')).toBeHidden();
    const again = page.getByRole('button', { name: 'Place the order again' });
    await expect(again).toBeFocused();
    await usableByEverybody(page);

    // back to now on the shop's clock, which never waited: the same order once more, and the code still works
    await page.clock.setSystemTime(Date.now());
    await again.click();
    await expect(page.getByText(/^We keep your things for you for (14:[0-5]\d|15:00) more\.$/)).toBeVisible();
    expect(await desk.left(mug.variant, 'chai-mug')).toBe(SAMPLE_LEFT - 2);
    await useCode(page).click();
    await expect(heading(page)).toHaveText('Thank you');
    // two mugs are ₹498, just under free delivery, so ₹49 comes on top: the same as in the cart
    await expect(page.getByText('Pay ₹547 in cash when the parcel comes.', { exact: true })).toBeVisible();
  } finally {
    await desk.set(mug.variant, SAMPLE_LEFT);
    await desk.close();
  }
});

test('cash orders go up to ₹5,000', async ({ page, browser }) => {
  const desk = await stockDesk(browser);
  const umbrella = await desk.find(UMBRELLA, 'Yellow');
  await desk.close();
  // nine umbrellas of ₹599 come to ₹5,391
  await open(page, '/');
  await putInCart(page, umbrella.variant, 9);
  await open(page, '/checkout');
  await expect(yours(page)).toContainText(/To pay in cash\s*₹5,391/);
  await expect(
    yours(page).getByText('Cash orders go up to ₹5,000. Take something out, or save it for later.'),
  ).toBeVisible();
  await expect(placeOrder(page)).toBeDisabled();
  await usableByEverybody(page);

  // one less, and it can be ordered
  await yours(page).getByRole('button', { name: 'Look at your cart' }).click();
  const cart = page.getByRole('dialog', { name: 'Cart' });
  await cart.getByRole('button', { name: 'One less' }).click();
  await expect(cart).toContainText(/To pay in cash\s*₹4,792/);
  await page.keyboard.press('Escape');
  await expect(cart).toBeHidden();
  await expect(yours(page)).toContainText(/To pay in cash\s*₹4,792/);
  await expect(page.getByText('Cash orders go up to ₹5,000. Take something out, or save it for later.')).toBeHidden();
  await expect(placeOrder(page)).toBeEnabled();
});
