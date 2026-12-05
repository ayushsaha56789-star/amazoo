import type { Page } from '@playwright/test';

import { addMug, confirming, fillIn, newNumber, placeOrder, restock, useCode, yours } from './buying';
import { expect, heading, open, test, usableByEverybody } from './test';

/** The shop itself: the pretend gateway has to send the shopper back to the order's page here, and to no other place. */
const SHOP = 'http://localhost:4200';

/** The pay page of the pretend gateway, which a laptop and the test website pay with: no money moves. */
const gatewayPage = (page: Page) => page.getByRole('heading', { level: 1, name: 'Pretend payment' });

/** What the order's page says once the money came. */
const paid = (page: Page, amount: string) =>
  page.getByText(`Paid ${amount} online: there is nothing to pay when the parcel comes.`);

/**
 * At the checkout, with paying online chosen: where it goes, "Place order", the code from the text, and on to the
 * gateway's page. Says the number of the order, as the gateway's page shows it.
 */
async function orderOnline(page: Page, phone: string): Promise<string> {
  await page.getByRole('radio', { name: /^Pay online now/ }).check();
  await expect(yours(page)).toContainText(/To pay now\s*₹298/);
  await expect(
    yours(page).getByText('Next, you type the code we text you, and then you pay on the page of our payment company.'),
  ).toBeVisible();
  await fillIn(page, phone);
  await placeOrder(page).click();
  await expect(confirming(page)).toBeVisible();
  await useCode(page).click();
  await expect(gatewayPage(page)).toBeVisible();
  const said = page.getByText(/^Order \d{3}-\d{3}-\d{3,}: ₹298$/);
  await expect(said).toBeVisible();
  return /\d{3}-\d{3}-\d{3,}/.exec((await said.textContent()) ?? '')![0];
}

/** "Back to the shop" on the gateway's page leads to the order's own page in the shop. */
async function backToTheShop(page: Page, number: string): Promise<void> {
  const back = page.getByRole('link', { name: 'Back to the shop' });
  await expect(back).toHaveAttribute('href', `${SHOP}/orders/${number}`);
  await back.click();
  await expect(page).toHaveURL(`${SHOP}/orders/${number}`);
  await expect(heading(page)).toHaveText(`Order ${number}`);
}

test.describe('paying online', () => {
  test('a guest pays online and comes back to the order, placed and paid; cancelled, the money goes back', async ({
    page,
    browser,
  }) => {
    const mug = await addMug(page);
    try {
      await open(page, '/checkout');
      // a laptop takes money online with the pretend gateway: the shopper chooses, and cash comes first
      await expect(page.getByRole('radio', { name: /^Cash on delivery/ })).toBeChecked();
      await expect(yours(page)).toContainText(/To pay in cash\s*₹298/);
      await page.getByRole('radio', { name: /^Pay online now/ }).check();
      await usableByEverybody(page);
      const number = await orderOnline(page, newNumber());

      await page.getByRole('button', { name: 'Pay ₹298' }).click();
      await expect(page.getByRole('heading', { level: 1, name: 'Paid' })).toBeVisible();
      await backToTheShop(page, number);

      // the order's page asks how the payment went, and the order is placed
      await expect(paid(page, '₹298')).toBeVisible({ timeout: 15_000 });
      const payment = page.getByRole('complementary', { name: 'Payment' });
      await expect(payment).toContainText(/Paid online\s*₹298/);
      await usableByEverybody(page);

      // cancelled, the money goes back to where it came from
      await page.getByRole('button', { name: 'Cancel order' }).click();
      await expect(page.getByText('Cancel this order? Your money goes back to how you paid.')).toBeVisible();
      await page.getByRole('button', { name: 'Yes, cancel it' }).click();
      await expect(page.getByRole('heading', { name: 'Cancelled' })).toBeVisible();
      await expect(
        page.getByText('The ₹298 you paid goes back to how you paid, within 5 to 7 working days.'),
      ).toBeVisible();
      await expect(payment).toContainText(/Goes back to you\s*₹298/);
    } finally {
      await restock(browser, mug);
    }
  });

  test('back from the gateway with the Back button, and after the bank said no, the shopper goes on paying', async ({
    page,
    browser,
  }) => {
    const mug = await addMug(page);
    try {
      await open(page, '/checkout');
      const number = await orderOnline(page, newNumber());

      // the browser's Back button leads to the order's page, which asks how the payment went: nothing is placed twice
      await page.goBack();
      await expect(page).toHaveURL(`${SHOP}/orders/${number}`);
      await expect(page.getByRole('heading', { name: 'Not paid yet' })).toBeVisible();
      await page.getByRole('button', { name: 'Go on paying' }).click();
      await expect(gatewayPage(page)).toBeVisible();

      // the bank says no: nothing is paid, and the order waits for its money
      await page.getByRole('button', { name: 'The bank says no' }).click();
      await expect(page.getByRole('heading', { level: 1, name: 'The bank said no' })).toBeVisible();
      await backToTheShop(page, number);
      await expect(page.getByRole('heading', { name: 'Not paid yet' })).toBeVisible();
      await expect(paid(page, '₹298')).toBeHidden();
      await usableByEverybody(page);

      // paid at the second go
      await page.getByRole('button', { name: 'Go on paying' }).click();
      await expect(gatewayPage(page)).toBeVisible();
      await page.getByRole('button', { name: 'Pay ₹298' }).click();
      await backToTheShop(page, number);
      await expect(paid(page, '₹298')).toBeVisible({ timeout: 15_000 });
    } finally {
      await restock(browser, mug);
    }
  });
});
