import {
  addMug,
  box,
  cartTab,
  confirming,
  fillIn,
  newNumber,
  own,
  placeOrder,
  putInCart,
  restock,
  SAMPLE_LEFT,
  shown,
  stateBox,
  stockDesk,
  UMBRELLA,
  useCode,
  yours,
} from './buying';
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

test('cash orders go up to ₹5,000, and an order over that is paid online', async ({ page, browser }) => {
  const desk = await stockDesk(browser);
  const umbrella = await desk.find(UMBRELLA, 'Yellow');
  await desk.close();
  // nine umbrellas of ₹599 come to ₹5,391
  await open(page, '/');
  await putInCart(page, umbrella.variant, 9);
  await open(page, '/checkout');
  // a laptop takes money online, with the pretend gateway: an order over the cash limit is paid online
  const cash = page.getByRole('radio', { name: /^Cash on delivery/ });
  await expect(cash).toBeDisabled();
  await expect(cash).toHaveAccessibleName(/Cash on delivery goes up to ₹5,000, so you pay this order online\.$/);
  await expect(page.getByRole('radio', { name: /^Pay online now/ })).toBeChecked();
  await expect(yours(page)).toContainText(/To pay now\s*₹5,391/);
  await expect(page.getByText('Cash orders go up to ₹5,000. Take something out, or save it for later.')).toBeHidden();
  await expect(placeOrder(page)).toBeEnabled();
  await usableByEverybody(page);

  // the cart says so too, and goes on to the checkout
  await cartTab(page).click();
  const cart = page.getByRole('dialog', { name: 'Cart' });
  await expect(cart).toContainText(/To pay online\s*₹5,391/);
  await expect(cart.getByText('Cash on delivery goes up to ₹5,000: you pay this order online.')).toBeVisible();
  await expect(cart.getByRole('button', { name: 'Go to checkout' })).toBeEnabled();

  // one less, and it can be paid in cash again
  await cart.getByRole('button', { name: 'One less' }).click();
  await expect(cart).toContainText(/To pay in cash\s*₹4,792/);
  await expect(cart.getByText('Cash on delivery goes up to ₹5,000: you pay this order online.')).toBeHidden();
  await page.keyboard.press('Escape');
  await expect(cart).toBeHidden();
  await expect(cash).toBeEnabled();
  await expect(cash).toBeChecked();
  await expect(yours(page)).toContainText(/To pay in cash\s*₹4,792/);
  await expect(placeOrder(page)).toBeEnabled();
});
