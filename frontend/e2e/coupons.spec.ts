import type { Page } from '@playwright/test';

import { ADMIN, asSampleOwner } from './admin';
import { addMug, cartTab, newNumber, order, putInCart, restock, yours } from './buying';
import { bigEnoughToPress, expect, fitsTheScreen, heading, open, test, usableByEverybody } from './test';

/** Usable with a screen reader and by touch, and nothing sticks out of a small screen. */
async function fine(page: Page): Promise<void> {
  // the menu stays at the top of a big screen, and a button half under it would be measured as too small
  await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }));
  await usableByEverybody(page);
  await bigEnoughToPress(page);
  await fitsTheScreen(page);
}

/** The bar at the bottom that says what just happened. */
const bar = (page: Page) => page.locator('ui-message-bar');

const COUPONS = `${ADMIN}/api/admin/coupons`;

/** Tests make only codes of their own that start with ZQ, a new one each run and screen, and stop them at the end. */
const newCode = () => `ZQ${String(Math.floor(Math.random() * 1e8)).padStart(8, '0')}`;

interface Coupons {
  coupons: { id: number; code: string; stoppable: boolean }[];
}

/** The admin API as the person signed in on this page: the key against forged requests comes from its cookie. */
async function ask(page: Page, method: 'GET' | 'POST', url: string): Promise<Coupons> {
  const key = (await page.context().cookies(ADMIN)).find((c) => c.name === 'XSRF-TOKEN')?.value ?? '';
  const answer = await page.request.fetch(url, { method, headers: { 'x-xsrf-token': decodeURIComponent(key) } });
  expect(answer.ok(), await answer.text()).toBe(true);
  return (await answer.json()) as Coupons;
}

/** Stops the coupon of the test if it still works, also after a run that stopped on the way. */
async function tidy(page: Page, code: string): Promise<void> {
  const { coupons } = await ask(page, 'GET', COUPONS);
  const coupon = coupons.find((c) => c.code === code);
  if (coupon?.stoppable) await ask(page, 'POST', `${COUPONS}/${coupon.id}/stop`);
}

test.describe('coupons', () => {
  // a code that is not there, and mistakes in the form of the staff, are answered with 422
  test.use({ expected: /\b422\b/ });

  test('the staff make a coupon, a shopper saves with it, and once it is stopped it takes nothing off', async ({
    page,
    browser,
  }) => {
    const code = newCode();
    const desk = await browser.newContext();
    const staff = await desk.newPage();
    await asSampleOwner(staff);
    let mug: number | undefined;
    try {
      await open(staff, `${ADMIN}/coupons`);
      await expect(heading(staff)).toHaveText('Coupons');
      await expect(staff).toHaveTitle('Coupons · Admin');
      await expect(staff.getByText('Asking the server.')).toHaveCount(0);
      await fine(staff);

      // a mistake is said at its box before the server is asked, and the box is ready for typing
      const making = staff.getByRole('form', { name: 'Make a coupon' });
      const codeBox = making.getByLabel('Code', { exact: true });
      const make = making.getByRole('button', { name: 'Make the coupon' });
      await make.click();
      await expect(making.getByText('A code has 4 to 20 capital letters and digits, such as DIWALI10.')).toBeVisible();
      await expect(codeBox).toBeFocused();

      // an amount off needs things of at least twice that amount: the server says so at its box
      await codeBox.fill(` ${code.slice(0, 4).toLowerCase()} ${code.slice(4)} `);
      await making.getByRole('radio', { name: 'An amount' }).check();
      await making.getByLabel('Amount off, in rupees').fill('50');
      const least = making.getByLabel('The things cost at least, in rupees');
      await least.fill('60');
      await make.click();
      await expect(
        making.getByText('With ₹50 off, the things cost at least ₹100: a coupon takes at most half of them off.'),
      ).toBeVisible();
      await expect(least).toBeFocused();

      await least.fill('300');
      await making.getByLabel('Orders in all').fill('5');
      await making.getByRole('checkbox', { name: 'One order for each mobile number' }).check();
      await make.click();
      await expect(bar(staff)).toContainText(`Made the coupon “${code}”.`);
      const row = staff.getByRole('list', { name: 'The coupons' }).getByRole('listitem').filter({ hasText: code });
      await expect(row.getByText('On', { exact: true })).toBeVisible();
      await expect(row).toContainText(
        '₹50 off, when your things come to ₹300 or more, for 5 orders in all, one order of each mobile number',
      );
      await expect(row).toContainText('Used in 0 of 5 orders');
      // the form is empty again, for the next coupon
      await expect(codeBox).toHaveValue('');

      // one code is one discount, for ever
      await codeBox.fill(code);
      await making.getByLabel('Percent off').fill('10');
      await make.click();
      await expect(
        making.getByText(`There was a coupon ${code} already. Please choose another code: one code is one discount, for ever.`),
      ).toBeVisible();

      // the shopper: a code that is not there says so next to the box
      mug = await addMug(page);
      await open(page, '/cart');
      const main = page.getByRole('main');
      const sums = main.locator('shop-cart-total dl');
      await main.getByRole('button', { name: 'Have a coupon code?' }).click();
      const typed = main.getByRole('textbox', { name: 'Coupon code' });
      const apply = main.getByRole('button', { name: 'Apply', exact: true });
      await expect(typed).toBeFocused();
      const wrong = newCode();
      await typed.fill(wrong);
      await apply.click();
      await expect(main.getByText(`There is no coupon ${wrong}. Please check the letters.`)).toBeVisible();
      await expect(typed).toBeFocused();

      // in small letters and with a space it is still the code; a mug of ₹249 is less than the coupon needs
      await typed.fill(`${code.slice(0, 4).toLowerCase()} ${code.slice(4)}`);
      await typed.press('Enter');
      await expect(main.getByText('Add ₹51 more to use this coupon.')).toBeVisible();
      const remove = main.getByRole('button', { name: `Remove the coupon ${code}` });
      await expect(remove).toBeFocused();
      await expect(sums).not.toContainText(`Coupon ${code}`);

      // two mugs come to ₹498, still below free delivery: ₹50 off the things, and ₹49 for the delivery
      await putInCart(page, mug, 2);
      await page.reload();
      await expect(main.getByText('You save ₹50')).toBeVisible();
      await expect(sums).toContainText(new RegExp(`Coupon ${code}\\s*−₹50`));
      await expect(sums).toContainText(/To pay in cash\s*₹497/);
      await usableByEverybody(page);
      await bigEnoughToPress(page);
      await fitsTheScreen(page);

      // taken out and put back with Undo
      await remove.click();
      await expect(page.getByText(`The coupon ${code} was taken out.`)).toBeVisible();
      await expect(sums).toContainText(/To pay in cash\s*₹547/);
      await page.getByRole('button', { name: 'Undo' }).click();
      await expect(main.getByText('You save ₹50')).toBeVisible();

      // the checkout shows it too, and the order keeps what it took
      await open(page, '/checkout');
      await expect(yours(page)).toContainText(new RegExp(`Coupon ${code}\\s*−₹50`));
      await expect(yours(page)).toContainText(/To pay in cash\s*₹497/);
      const number = await order(page, newNumber());
      await expect(page.getByText(`The coupon ${code} saved you ₹50.`)).toBeVisible();
      await expect(page.getByText('Pay ₹497 in cash when the parcel comes.', { exact: true })).toBeVisible();

      await open(page, `/orders/${number}`);
      await expect(page.getByRole('main').locator('dl')).toContainText(new RegExp(`Coupon ${code}\\s*−₹50`));

      // whoever packs it knows that the cash to collect is after the coupon
      await open(staff, `${ADMIN}/orders/${number}`);
      await expect(
        staff.getByText(`The coupon ${code} took ₹50 off the things: the amount above is after it.`),
      ).toBeVisible();
      await expect(staff.getByText('₹497 to collect in cash', { exact: false })).toBeVisible();

      // stopped: the coupon asks first, then takes nothing off, also in carts that have it
      await open(staff, `${ADMIN}/coupons`);
      await expect(row).toContainText('Used in 1 of 5 orders');
      await row.getByRole('button', { name: `Stop the coupon ${code}` }).click();
      await expect(row).toContainText('It takes nothing off from now on');
      const sure = staff.getByRole('button', { name: 'Yes, stop it' });
      await expect(sure).toBeFocused();
      await sure.click();
      await expect(bar(staff)).toContainText(`Stopped the coupon “${code}”.`);
      await expect(row).toContainText(/Stopped on \d{1,2} [A-Z][a-z]+/);
      await expect(row.getByRole('button', { name: `Stop the coupon ${code}` })).toHaveCount(0);

      await addMug(page);
      await open(page, '/cart');
      await main.getByRole('button', { name: 'Have a coupon code?' }).click();
      await typed.fill(code);
      await apply.click();
      await expect(main.getByText(`The coupon ${code} is not given any more.`)).toBeVisible();
    } finally {
      try {
        await tidy(staff, code);
      } finally {
        await desk.close();
        if (mug !== undefined) await restock(browser, mug);
      }
    }
  });

  test('a code typed in the cart drawer is sent too, with "Apply" and with Enter', async ({ page }) => {
    await addMug(page);
    await cartTab(page).click();
    const cart = page.getByRole('dialog', { name: 'Cart' });
    await cart.getByRole('button', { name: 'Have a coupon code?' }).click();
    const typed = cart.getByRole('textbox', { name: 'Coupon code' });
    await expect(typed).toBeFocused();

    // a tap in the drawer is not taken for a tap beside it, which would cancel it: "Apply" asks the shop
    const wrong = newCode();
    await typed.fill(wrong);
    await cart.getByRole('button', { name: 'Apply', exact: true }).click();
    await expect(cart.getByText(`There is no coupon ${wrong}. Please check the letters.`)).toBeVisible();
    await expect(typed).toBeFocused();

    // Enter sends the box too; an empty one is answered at once, without asking the shop
    await typed.fill('');
    await typed.press('Enter');
    await expect(cart.getByText('Type the code of your coupon.')).toBeVisible();
    await expect(typed).toBeFocused();
    await expect(cart).toBeVisible();
  });
});
