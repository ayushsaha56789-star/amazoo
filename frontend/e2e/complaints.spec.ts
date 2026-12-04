import type { Browser, Page } from '@playwright/test';

import { ADMIN, asSampleOwner } from './admin';
import { addMug, newNumber, order, restock, shown, useCode } from './buying';
import { bigEnoughToPress, expect, fitsTheScreen, heading, open, test, usableByEverybody } from './test';

/** Usable with a screen reader and by touch, and nothing sticks out of a small screen. */
async function fine(page: Page): Promise<void> {
  // the menu stays at the top of a big screen, and a button half under it would be measured as too small
  await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }));
  await usableByEverybody(page);
  await bigEnoughToPress(page);
  await fitsTheScreen(page);
}

/** The admin website as the sample owner, in a browser of its own. */
async function desk(browser: Browser): Promise<{ staff: Page; close: () => Promise<void> }> {
  const context = await browser.newContext();
  const staff = await context.newPage();
  await asSampleOwner(staff);
  return { staff, close: () => context.close() };
}

/** A shopper in a browser of their own, as big as a laptop's. */
async function shopper(browser: Browser): Promise<{ page: Page; close: () => Promise<void> }> {
  const context = await browser.newContext({
    baseURL: 'http://localhost:4200',
    locale: 'en-IN',
    timezoneId: 'Asia/Kolkata',
  });
  return { page: await context.newPage(), close: () => context.close() };
}

/** Signs in on the account page, with the code from the test inbox. */
async function signIn(page: Page, number: string): Promise<void> {
  await open(page, '/account');
  await page.getByRole('textbox', { name: 'Mobile number' }).fill(number);
  await page.getByRole('button', { name: 'Send code' }).click();
  await useCode(page).click();
  await expect(heading(page)).toHaveText('Your account');
}

/** The number of the complaint on its page: C-123456. */
async function complaintNumber(page: Page): Promise<string> {
  await expect(heading(page)).toHaveText(/^Complaint C-\d{6}$/);
  return /C-\d{6}/.exec((await heading(page).textContent()) ?? '')![0];
}

test('a shopper complains about an order without writing to anyone, and a person answers and resolves it', async ({
  page,
  browser,
}) => {
  test.slow();
  const mug = await addMug(page);
  const admin = await desk(browser);
  try {
    await open(page, '/checkout');
    const phone = newNumber();
    const number = await order(page, phone);

    // from the page of the order: who ordered as a guest signs in, and is back at the form with that order chosen
    await open(page, `/orders/${number}`);
    await page.getByRole('link', { name: 'Something wrong? Make a complaint' }).click();
    await expect(heading(page)).toHaveText('Make a complaint');
    await expect(page.getByText('Please sign in first.')).toBeVisible();
    await page.getByRole('main').getByRole('link', { name: 'Sign in' }).click();
    await page.getByRole('textbox', { name: 'Mobile number' }).fill(phone);
    await page.getByRole('button', { name: 'Send code' }).click();
    await useCode(page).click();
    await expect(heading(page)).toHaveText('Make a complaint');
    await expect(page.getByRole('combobox', { name: /^Which order\?/ })).toHaveValue(number);
    await page.getByRole('radio', { name: 'Delivery', exact: true }).check();
    await page.getByRole('textbox', { name: 'What happened?' }).fill('The parcel has not come yet.\nNobody called.');
    await fine(page);
    await page.getByRole('button', { name: 'Send the complaint' }).click();
    const complaint = await complaintNumber(page);
    await expect(page.getByRole('heading', { name: 'Waiting for our answer' })).toBeVisible();
    await expect(page.getByText('A person answers you by', { exact: false })).toBeVisible();
    await expect(page.getByRole('link', { name: number, exact: true })).toBeVisible();
    await fine(page);

    // who answers shoppers finds it, with the text that confirmed it
    const { staff } = admin;
    await staff.goto(`${ADMIN}/complaints`);
    await staff.getByRole('searchbox', { name: /^Find a complaint/ }).fill(complaint);
    await staff.getByRole('button', { name: 'Find' }).click();
    const line = staff.getByRole('list', { name: 'Complaints' }).getByRole('listitem');
    await expect(line).toHaveCount(1);
    await expect(line).toContainText(`Delivery, order ${number}`);
    await expect(line).toContainText('Answer by');
    await line.getByRole('link', { name: complaint, exact: true }).click();
    await expect(staff.getByRole('heading', { level: 1 })).toHaveText(`Complaint ${complaint}`);
    await expect(staff.getByText('The parcel has not come yet.', { exact: false })).toBeVisible();
    const told = staff.getByRole('region', { name: /^Texts and emails to / });
    await expect(told).toContainText(`we have your complaint ${complaint}.`);
    const answer = staff.getByRole('textbox', { name: /^Your answer/ });
    await answer.fill('Sorry for the wait. The courier brings it tomorrow.');
    await staff.getByRole('button', { name: 'Send the answer' }).click();
    await expect(staff.getByText('Answered', { exact: true })).toBeVisible();

    // the shopper reads the answer, from the shop, and adds to it
    await page.reload();
    await expect(page.getByRole('heading', { name: 'Answered' })).toBeVisible();
    await expect(page.getByText('Sorry for the wait. The courier brings it tomorrow.')).toBeVisible();
    await page.getByRole('textbox', { name: 'Add to your complaint' }).fill('Thank you, I wait for it.');
    await page.getByRole('button', { name: 'Send', exact: true }).click();
    await expect(page.getByText('Sent. A person reads it with your complaint.')).toBeVisible();
    await expect(page.getByText('Thank you, I wait for it.')).toBeVisible();

    // the shop sees that the shopper wrote again, and closes it with what was done
    await staff.reload();
    await expect(staff.getByText('New message', { exact: true })).toBeVisible();
    await staff.getByRole('textbox', { name: /^Put right\?/ }).fill('The parcel came the next day.');
    await staff.getByRole('button', { name: 'Close the complaint' }).click();
    await expect(staff.getByText('Closed', { exact: true })).toBeVisible();
    await expect(answer).toHaveCount(0);

    await page.reload();
    await expect(page.getByRole('heading', { name: 'Resolved' })).toBeVisible();
    await expect(page.getByText('The parcel came the next day.')).toBeVisible();
    await expect(page.getByRole('textbox', { name: 'Add to your complaint' })).toHaveCount(0);
    await expect(page.getByRole('link', { name: 'make a new complaint' })).toBeVisible();

    // all the complaints of the account, from the account page
    await open(page, '/account');
    await page.getByRole('link', { name: 'Your complaints' }).click();
    await expect(heading(page)).toHaveText('Your complaints');
    const card = page.getByRole('listitem').filter({ hasText: complaint });
    await expect(card).toContainText('Resolved');
    await expect(card).toContainText(`About delivery, order ${number}`);
    await fine(page);
  } finally {
    await admin.close();
    await restock(browser, mug);
  }
});

test.describe('the admin website', () => {
  // a form sent with a box wrong is answered with a no, and the browser reports the answer
  test.use({ expected: /\b422\b/ });

  test('who answers shoppers is told what is wrong at the box, and finds the texts to a phone', async ({
    page,
    browser,
  }) => {
    // two people sign in, and three pages are checked for everybody
    test.slow();
    const buyer = await shopper(browser);
    try {
      const phone = newNumber();
      await signIn(buyer.page, phone);
      await open(buyer.page, '/complaints/new');
      await buyer.page.getByRole('radio', { name: 'Something else', exact: true }).check();
      await buyer.page.getByRole('textbox', { name: 'What happened?' }).fill('My sign-in code came late.');
      await buyer.page.getByRole('button', { name: 'Send the complaint' }).click();
      const complaint = await complaintNumber(buyer.page);

      await asSampleOwner(page);
      await page.goto(`${ADMIN}/complaints`);
      await expect(page.getByRole('heading', { level: 1 })).toHaveText('Complaints');
      await page.getByRole('searchbox', { name: /^Find a complaint/ }).fill(phone);
      await page.getByRole('button', { name: 'Find' }).click();
      const line = page.getByRole('list', { name: 'Complaints' }).getByRole('listitem');
      await expect(line).toHaveCount(1);
      await expect(line).toContainText(complaint);
      await expect(line).toContainText('Something else');
      await expect(line).toContainText('My sign-in code came late.');
      await expect(line).toContainText(shown(phone));
      await fine(page);

      await line.getByRole('link', { name: complaint, exact: true }).click();
      await expect(page.getByRole('heading', { level: 1 })).toHaveText(`Complaint ${complaint}`);
      await expect(page.getByText('Waiting for a first answer', { exact: true })).toBeVisible();
      // the text with the code went out; the code itself stays hidden
      const texts = page.getByRole('region', { name: `Texts and emails to ${shown(phone)} in the last week` });
      await expect(texts).toContainText('Sign-in code');
      await expect(texts).toContainText('••••••');
      await expect(texts).not.toContainText(/\d is your/);
      // on a laptop no text leaves the shop
      await expect(texts).toContainText('Only in the test inbox: a test shop sends nothing');
      await fine(page);

      // an empty answer is said at its box
      await page.getByRole('button', { name: 'Send the answer' }).click();
      const answer = page.getByRole('textbox', { name: /^Your answer/ });
      await expect(answer).toBeFocused();
      await expect(answer).toHaveAccessibleDescription('Please write the answer.');
      await answer.fill('Texts can take a few minutes. Please try again.');
      await page.getByRole('button', { name: 'Send the answer' }).click();
      await expect(page.getByText('Answered', { exact: true })).toBeVisible();
      await expect(answer).toHaveValue('');

      // the texts of a number, from the list
      await page.getByRole('link', { name: 'All complaints' }).click();
      const number = page.getByRole('textbox', { name: 'Mobile number', exact: true });
      await number.fill('12345');
      await page.getByRole('button', { name: 'Show what was sent' }).click();
      await expect(number).toBeFocused();
      await expect(number).toHaveAccessibleDescription('Type a 10-digit mobile number, such as 98765 43210.');
      await number.fill(phone);
      await page.getByRole('button', { name: 'Show what was sent' }).click();
      await expect(page.getByText(`to ${shown(phone)} in the last week.`, { exact: false })).toBeVisible();
      const sent = page.getByRole('list', { name: 'Texts and emails' });
      await expect(sent).toContainText(`we answered your complaint ${complaint}.`);
      await expect(sent).not.toContainText(/\d is your/);
      await fine(page);
    } finally {
      await buyer.close();
    }
  });
});

test.describe('mistakes', () => {
  // a form sent with a box wrong is answered with a no, and a complaint of somebody else is not found
  test.use({ expected: /status of (404|422)/ });

  test('a guest signs in first, and the form says what is wrong at its box', async ({ page }) => {
    await open(page, '/complaints');
    await expect(page.getByText('Please sign in first.')).toBeVisible();
    await open(page, '/complaints/new');
    await expect(page.getByText('Please sign in first.')).toBeVisible();
    await expect(page.getByRole('button', { name: 'Send the complaint' })).toHaveCount(0);

    await signIn(page, newNumber());
    await open(page, '/complaints');
    await expect(page.getByText('No complaints.')).toBeVisible();
    await page.getByRole('link', { name: 'Make a complaint' }).click();
    await expect(heading(page)).toHaveText('Make a complaint');
    // no orders yet: only "None" to choose
    await expect(page.getByRole('combobox', { name: /^Which order\?/ }).getByRole('option')).toHaveCount(1);
    await page.getByRole('button', { name: 'Send the complaint' }).click();
    await expect(page.getByText('Please choose what it is about.')).toBeVisible();
    await expect(page.locator('#complaint-about')).toBeFocused();
    await page.getByRole('radio', { name: 'Something else', exact: true }).check();
    await page.getByRole('button', { name: 'Send the complaint' }).click();
    const words = page.getByRole('textbox', { name: 'What happened?' });
    await expect(words).toBeFocused();
    await expect(words).toHaveAccessibleDescription(/^Please write what happened\./);
    await fine(page);
    await words.fill('The pages were slow today.');
    await page.getByRole('button', { name: 'Send the complaint' }).click();
    const complaint = await complaintNumber(page);

    // an empty reply is said at its box
    await page.getByRole('button', { name: 'Send', exact: true }).click();
    const more = page.getByRole('textbox', { name: 'Add to your complaint' });
    await expect(more).toBeFocused();
    await expect(more).toHaveAccessibleDescription('Please write what you would like to add.');

    await page.getByRole('link', { name: 'Your complaints' }).click();
    await expect(page.getByRole('link', { name: `Complaint ${complaint}` })).toBeVisible();

    // a complaint of another account is not found
    await open(page, '/complaints/C-999999');
    await expect(page.getByText('We cannot find this complaint.')).toBeVisible();
  });
});
