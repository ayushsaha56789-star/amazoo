import type { Page } from '@playwright/test';

import { addMug, inbox, MUG, newNumber, order, restock, shown, useCode, yours } from './buying';
import {
  bigEnoughToPress,
  expect,
  fitsTheScreen,
  heading,
  open,
  seenMoving,
  stillness,
  test,
  usableByEverybody,
  watchMovement,
  wideLetters,
} from './test';

/** The side of the order that says what is paid, and how. */
const payment = (page: Page) => page.getByRole('complementary', { name: 'Payment' });
const ordersTab = (page: Page) => page.getByRole('link', { name: 'Orders', exact: true });
/** The card of one order in "Your orders". */
const card = (page: Page, number: string) =>
  page.getByRole('listitem').filter({ has: page.getByRole('link', { name: `Order ${number}`, exact: true }) });
const phoneBox = (page: Page) => page.getByRole('textbox', { name: 'Mobile number' });

/** The day the done step says the parcel comes: "Friday 5 December". */
async function arrivalDay(page: Page): Promise<string> {
  const said = page.getByText(/^It arrives on .+ at$/);
  await expect(said).toBeVisible();
  return /^It arrives on (.+) at$/.exec(((await said.textContent()) ?? '').replace(/\s+/g, ' ').trim())![1];
}

test('two mugs cost the same in the cart, at the checkout and on the order', async ({ page, browser }) => {
  const number = newNumber();
  const mug = await addMug(page);
  try {
    // the cart: one mug more
    await open(page, '/cart');
    await page.getByRole('listitem').filter({ hasText: MUG }).getByRole('button', { name: 'One more' }).click();
    const cart = page.getByRole('complementary').filter({ hasText: 'To pay in cash' });
    await expect(cart).toContainText(/Items \(2\)\s*₹498/);
    await expect(cart).toContainText(/Delivery\s*₹49/);
    await expect(cart).toContainText(/To pay in cash\s*₹547/);

    // the checkout
    await cart.getByRole('button', { name: 'Go to checkout' }).click();
    await expect(heading(page)).toHaveText('Checkout');
    await expect(yours(page)).toContainText(/Items \(2\)\s*₹498/);
    await expect(yours(page)).toContainText(/Delivery\s*₹49/);
    await expect(yours(page)).toContainText(/To pay in cash\s*₹547/);
    await watchMovement(page);
    const placed = await order(page, number);
    await expect(page.getByText('Pay ₹547 in cash when the parcel comes.', { exact: true })).toBeVisible();
    const day = await arrivalDay(page);

    // the tick is drawn, and then it stays
    const tick = page.locator('.seal path');
    await stillness(page);
    expect(await seenMoving(page)).toContainEqual(expect.stringMatching(/^path /));
    await expect(tick).toHaveCSS('stroke-dashoffset', '0px');

    // the order, as a bill: the same amount once more
    await page.getByRole('link', { name: 'See your order' }).click();
    await expect(heading(page)).toHaveText(`Order ${placed}`);
    await expect(page).toHaveTitle(new RegExp(`^Order ${placed} - `));
    await expect(ordersTab(page)).toHaveAttribute('aria-current', 'page');
    await expect(payment(page)).toContainText(/Items \(2\)\s*₹498/);
    await expect(payment(page)).toContainText(/Delivery\s*₹49/);
    await expect(payment(page)).toContainText(/To pay in cash\s*₹547/);
    await expect(payment(page)).toContainText('Cash on delivery');
    await expect(page.getByRole('heading', { name: `Arrives ${day}` })).toBeVisible();
    await expect(page.getByText(/^Placed \d{1,2} [A-Z][a-z]+\. Pay ₹547 in cash when the parcel comes\.$/)).toBeVisible();
    const things = page.getByRole('region', { name: 'What you ordered' }).getByRole('listitem');
    await expect(things).toHaveCount(1);
    await expect(things).toContainText(MUG);
    await expect(things).toContainText('₹498');
    await expect(things).toContainText('2 × ₹249');
    const where = page.getByRole('region', { name: 'Where it goes' });
    await expect(where).toContainText('Asha Rao');
    await expect(where).toContainText('Bengaluru, Karnataka 560001');
    await expect(where).toContainText(`Mobile number ${shown(number)}`);
    await usableByEverybody(page);
    await bigEnoughToPress(page);
    await fitsTheScreen(page);
    await wideLetters(page);

    // "Your orders" has it on top
    await page.getByRole('link', { name: 'Your orders' }).click();
    await expect(heading(page)).toHaveText('Your orders');
    await expect(page).toHaveTitle(/^Your orders - /);
    await expect(ordersTab(page)).toHaveAttribute('aria-current', 'page');
    const mine = card(page, placed);
    await expect(mine).toContainText('₹547');
    await expect(mine).toContainText(new RegExp(`Placed \\d{1,2} [A-Z][a-z]+ · 2 × ${MUG}`));
    await expect(mine).toContainText(`Arrives ${day}`);
    await expect(page.getByText('These are the orders placed on this browser.')).toBeVisible();
    await stillness(page);
    await usableByEverybody(page);
    await bigEnoughToPress(page);
    await fitsTheScreen(page);

    // the whole card opens the order
    await mine.click();
    await expect(heading(page)).toHaveText(`Order ${placed}`);
  } finally {
    await restock(browser, mug);
  }
});

test('with no orders yet, the page says where they will be', async ({ page }) => {
  await open(page, '/orders');
  await expect(heading(page)).toHaveText('Your orders');
  await expect(page.getByText('No orders yet.')).toBeVisible();
  await expect(page.getByText('What you order shows here, with the day it arrives.')).toBeVisible();
  await expect(page.getByText('Ordered on another phone or computer, or long ago?')).toBeVisible();
  await stillness(page);
  await usableByEverybody(page);
  await bigEnoughToPress(page);
  await fitsTheScreen(page);
  await page.getByRole('link', { name: 'Go to the shop' }).click();
  await expect(heading(page)).not.toHaveText('Your orders');
});

test.describe('an order is seen only where it belongs', () => {
  // another browser asks for an order that is not its own, and the server says it has no such order
  test.use({ expected: /\b404\b/ });

  test('a guest keeps the order in an account, and then sees it on another device', async ({ page, browser }) => {
    // an order, two sign-ins and two browsers
    test.slow();
    const number = newNumber();
    const mug = await addMug(page);
    const elsewhere = await browser.newContext();
    try {
      await open(page, '/checkout');
      const placed = await order(page, number);

      // on a laptop, the link to the order shows nothing of it
      const laptop = await elsewhere.newPage();
      await open(laptop, `/orders/${placed}`);
      await expect(laptop.getByText('We cannot find this order.')).toBeVisible();
      await expect(laptop.getByText('It may have been placed on another phone or computer.')).toBeVisible();
      await expect(laptop.getByText('Asha Rao')).toBeHidden();
      await usableByEverybody(laptop);

      // the done step offers an account, with the number of the order, and goes on to the order
      await page.getByRole('link', { name: 'Sign in with this number' }).click();
      await expect(heading(page)).toHaveText('Sign in');
      await expect(phoneBox(page)).toHaveValue(number);
      await page.getByRole('button', { name: 'Send code' }).click();
      await expect(page.getByText(shown(number), { exact: true })).toBeVisible();
      await useCode(page).click();
      await expect(heading(page)).toHaveText(`Order ${placed}`);
      await expect(page.getByRole('link', { name: 'Account', exact: true })).toBeVisible();
      await expect(payment(page)).toContainText(/To pay in cash\s*₹298/);
      await page.getByRole('link', { name: 'Your orders' }).click();
      await expect(card(page, placed)).toContainText('₹298');
      await expect(page.getByText('These are the orders placed on this browser.')).toBeHidden();

      // the laptop signs in with the same number, and has it too
      await open(laptop, '/account');
      await phoneBox(laptop).fill(number);
      await laptop.getByRole('button', { name: 'Send code' }).click();
      await expect(inbox(laptop)).toBeVisible();
      await useCode(laptop).click();
      await expect(heading(laptop)).toHaveText('Your account');
      await open(laptop, `/orders/${placed}`);
      await expect(heading(laptop)).toHaveText(`Order ${placed}`);
      await expect(payment(laptop)).toContainText(/To pay in cash\s*₹298/);
      await open(laptop, '/orders');
      await expect(card(laptop, placed)).toBeVisible();
    } finally {
      await elsewhere.close();
      await restock(browser, mug);
    }
  });
});
