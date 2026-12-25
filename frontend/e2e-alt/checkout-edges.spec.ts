import type { Page, Request } from '@playwright/test';

import {
  addMug,
  box,
  cartTab,
  confirming,
  fillIn,
  inbox,
  newNumber,
  order,
  placeOrder,
  putInCart,
  restock,
  shown,
  useCode,
  yours,
} from './buying';
import {
  expect,
  heading,
  open,
  seenMoving,
  stillness,
  test,
  usableByEverybody,
  watchMovement,
} from './test';

/** What can go wrong at the checkout, from the plan's list, as the shopper sees it. */

const codeBox = (page: Page) => box(page, 'The code from the text');
const isPlacing = (r: Request) =>
  r.method() === 'POST' && new URL(r.url()).pathname === '/api/shop/orders';

/** How many texts with a code to confirm an order went to a number. */
async function orderTexts(page: Page, number: string): Promise<number> {
  const answer = await page.request.get(
    `/api/shop/test-inbox?${new URLSearchParams({ phone: number })}`,
  );
  expect(answer.ok(), await answer.text()).toBe(true);
  const texts = ((await answer.json()) as { texts: { body: string }[] }).texts;
  return texts.filter((t) => /code to confirm your order/.test(t.body)).length;
}

test.describe('when the server says no', () => {
  // the server says no to what it was sent, and the browser reports the answer
  test.use({ expected: /\b422\b/ });

  test('a total made up in the browser is not believed', async ({ page, browser }) => {
    const number = newNumber();
    const mug = await addMug(page);
    try {
      await open(page, '/checkout');
      await fillIn(page, number);
      await expect(yours(page)).toContainText(/To pay in cash\s*₹298/);

      // the page sends ₹1 instead of the ₹298 it shows
      await page.route(
        '**/api/shop/orders',
        (route) =>
          isPlacing(route.request())
            ? route.continue({
                postData: JSON.stringify({ ...route.request().postDataJSON(), total: '1.00' }),
              })
            : route.fallback(),
        { times: 1 },
      );
      await placeOrder(page).click();
      await expect(
        yours(page).getByText(
          'The total is ₹298 now. Please look at it again before you place the order.',
        ),
      ).toBeVisible();
      await expect(yours(page).getByRole('button', { name: 'Look at your cart' })).toBeVisible();
      await expect(yours(page)).toContainText(/To pay in cash\s*₹298/);
      await expect(confirming(page)).toBeHidden();
      expect(await orderTexts(page, number)).toBe(0);
      await usableByEverybody(page);

      // the next press is the order, for what the server says
      await placeOrder(page).click();
      await expect(confirming(page)).toBeVisible();
      await useCode(page).click();
      await expect(heading(page)).toHaveText('Thank you');
      await expect(
        page.getByText('Pay ₹298 in cash when the parcel comes.', { exact: true }),
      ).toBeVisible();
    } finally {
      await restock(browser, mug);
    }
  });

  test('a cart that changed meanwhile is shown again before anything is ordered', async ({
    page,
    browser,
  }) => {
    const number = newNumber();
    const mug = await addMug(page);
    try {
      await open(page, '/checkout');
      await fillIn(page, number);
      await expect(yours(page)).toContainText(/To pay in cash\s*₹298/);

      // a second mug, put in where this page does not see it
      await putInCart(page, mug, 2);
      await placeOrder(page).click();
      await expect(
        yours(page).getByText('Your cart changed in the meantime. Please look at it again.'),
      ).toBeVisible();
      await expect(yours(page)).toContainText(/Items \(2\)\s*₹498/);
      await expect(yours(page)).toContainText(/To pay in cash\s*₹547/);
      await expect(confirming(page)).toBeHidden();
      expect(await orderTexts(page, number)).toBe(0);

      // what the shopper has now seen is what is ordered
      await placeOrder(page).click();
      await expect(confirming(page)).toBeVisible();
      await useCode(page).click();
      await expect(heading(page)).toHaveText('Thank you');
      await expect(
        page.getByText('Pay ₹547 in cash when the parcel comes.', { exact: true }),
      ).toBeVisible();
    } finally {
      await restock(browser, mug);
    }
  });

  test('a wrong code is said at its box, and the right one still confirms', async ({
    page,
    browser,
  }) => {
    const number = newNumber();
    const mug = await addMug(page);
    try {
      await open(page, '/checkout');
      await fillIn(page, number);
      await placeOrder(page).click();
      await expect(confirming(page)).toBeVisible();
      const text = inbox(page).getByText(/code to confirm your order/);
      const right = /\b\d{6}\b/.exec((await text.textContent()) ?? '')![0];
      const wrong = right.slice(0, 5) + String((Number(right[5]) + 1) % 10);

      // six digits are sent by themselves
      await codeBox(page).fill(wrong);
      await expect(
        page.getByText('That code is not right. 4 tries left.', { exact: true }),
      ).toBeVisible();
      await expect(codeBox(page)).toBeFocused();
      await expect(codeBox(page)).toHaveAttribute('aria-invalid', 'true');
      await expect(heading(page)).toHaveText('Checkout');
      await usableByEverybody(page);

      await codeBox(page).fill(right);
      await expect(heading(page)).toHaveText('Thank you');
      expect(await orderTexts(page, number)).toBe(1);
    } finally {
      await restock(browser, mug);
    }
  });
});

test('a code that did not come can be asked for again, and the new one confirms', async ({
  page,
  browser,
}) => {
  // a second code goes only after half a minute, on the shop's own clock
  test.slow();
  const number = newNumber();
  const mug = await addMug(page);
  try {
    await open(page, '/checkout');
    await fillIn(page, number);
    const placing = page.waitForResponse((r) => isPlacing(r.request()));
    await placeOrder(page).click();
    const placed = ((await (await placing).json()) as { number: string }).number;
    await expect(confirming(page)).toBeVisible();
    await expect(page.getByText(/^You can ask for a new code in \d+ seconds\.$/)).toBeVisible();
    const text = inbox(page).getByText(/code to confirm your order/);
    const first = (await text.textContent()) ?? '';

    const resend = page.getByRole('button', { name: 'Send a new code' });
    await expect(resend).toBeVisible({ timeout: 40_000 });
    await resend.click();
    await expect(text).not.toHaveText(first);
    expect(await orderTexts(page, number)).toBe(2);
    await expect(codeBox(page)).toBeFocused();
    // the next one waits longer
    await expect(
      page.getByText(/^You can ask for a new code in (1:00|5\d seconds)\.$/),
    ).toBeVisible();
    await usableByEverybody(page);

    await useCode(page).click();
    await expect(heading(page)).toHaveText('Thank you');
    await expect(page.getByText(`Order number ${placed}`, { exact: true })).toBeVisible();
  } finally {
    await restock(browser, mug);
  }
});

test('after the order, going back or loading the page again orders nothing more', async ({
  page,
  browser,
}) => {
  const mug = await addMug(page);
  try {
    await open(page, '/checkout');
    const placed = await order(page, newNumber());

    await page.reload({ waitUntil: 'networkidle' });
    await expect(heading(page)).toHaveText('Checkout');
    await expect(page.getByText('Your cart is empty.', { exact: true })).toBeVisible();
    await expect(placeOrder(page)).toBeHidden();

    await page.goBack({ waitUntil: 'networkidle' });
    await expect(cartTab(page)).toHaveAccessibleName('Cart');
    await page.goForward({ waitUntil: 'networkidle' });
    await expect(page.getByText('Your cart is empty.', { exact: true })).toBeVisible();

    await open(page, '/orders');
    await expect(page.getByRole('link', { name: /^Order \d{3}-\d{3}-\d{3,}$/ })).toHaveCount(1);
    await expect(page.getByRole('link', { name: `Order ${placed}`, exact: true })).toBeVisible();
  } finally {
    await restock(browser, mug);
  }
});

test.describe('when the connection drops', () => {
  // the answer that never arrived
  test.use({ expected: /net::ERR_FAILED/ });

  test('the answer to "Place order" is lost, and the next press is the same order', async ({
    page,
    browser,
  }) => {
    const number = newNumber();
    const mug = await addMug(page);
    try {
      await open(page, '/checkout');
      await fillIn(page, number);

      // the shop gets the order and texts the code, but its answer is lost on the way
      let first = '';
      await page.route(
        '**/api/shop/orders',
        async (route) => {
          if (!isPlacing(route.request())) return route.fallback();
          first = ((await (await route.fetch()).json()) as { number: string }).number;
          await route.abort('failed');
        },
        { times: 1 },
      );
      await placeOrder(page).click();
      await expect(
        yours(page).getByText('We cannot reach the shop. Check your connection and try again.', {
          exact: true,
        }),
      ).toBeVisible();
      await expect(confirming(page)).toBeHidden();
      expect(first).toMatch(/^\d{3}-\d{3}-\d{3,}$/);

      // the same press once more: the same order, and no second text
      await placeOrder(page).click();
      await expect(confirming(page)).toBeVisible();
      expect(await orderTexts(page, number)).toBe(1);
      await useCode(page).click();
      await expect(heading(page)).toHaveText('Thank you');
      await expect(page.getByText(`Order number ${first}`, { exact: true })).toBeVisible();
    } finally {
      await restock(browser, mug);
    }
  });
});

test('a shopper who signed in orders with one press, without a code', async ({ page, browser }) => {
  const number = newNumber();
  await open(page, '/account');
  await page.getByRole('textbox', { name: 'Mobile number' }).fill(number);
  await page.getByRole('button', { name: 'Send code' }).click();
  await useCode(page).click();
  await expect(heading(page)).toHaveText('Your account');

  const mug = await addMug(page);
  try {
    await open(page, '/checkout');
    await expect(
      page.getByText(`The order goes with ${shown(number)}, the number you signed in with.`),
    ).toBeVisible();
    await expect(page.getByText('Your order is placed at once.', { exact: true })).toBeVisible();
    await box(page, 'PIN code').fill('560001');
    await expect(box(page, 'Town or city')).toHaveValue('Bengaluru');
    await box(page, 'Full name').fill('Asha Rao');
    await box(page, 'House or flat, and building').fill('Flat 12, Lake View Apartments');
    const placing: Request[] = [];
    page.on('request', (r) => isPlacing(r) && placing.push(r));

    await placeOrder(page).click();
    await expect(heading(page)).toHaveText('Thank you');
    await expect(confirming(page)).toBeHidden();
    expect(placing).toHaveLength(1);
    expect(await orderTexts(page, number)).toBe(0);
    await expect(
      page.getByText('Pay ₹298 in cash when the parcel comes.', { exact: true }),
    ).toBeVisible();
    // an account already: nothing to sign in to
    await expect(page.getByRole('link', { name: 'Sign in with this number' })).toBeHidden();

    await page.getByRole('link', { name: 'See your order' }).click();
    await expect(heading(page)).toHaveText(/^Order \d{3}-\d{3}-\d{3,}$/);
    await expect(page.getByRole('region', { name: 'Where it goes' })).toContainText(
      `Mobile number ${shown(number)}`,
    );
  } finally {
    await restock(browser, mug);
  }
});

test.describe('for people who want no movement', () => {
  test.use({ contextOptions: { reducedMotion: 'reduce' } });

  test('the tick is there at once', async ({ page, browser }) => {
    const mug = await addMug(page);
    try {
      await open(page, '/checkout');
      await fillIn(page, newNumber());
      await placeOrder(page).click();
      await expect(confirming(page)).toBeVisible();
      await stillness(page);
      await watchMovement(page);
      await useCode(page).click();
      await expect(heading(page)).toHaveText('Thank you');
      await expect(page.locator('.seal path')).toHaveCSS('stroke-dashoffset', '0px');
      // long enough for the tick to have been drawn, had it been
      await page.waitForTimeout(800);
      expect(await seenMoving(page)).toEqual([]);
    } finally {
      await restock(browser, mug);
    }
  });
});
