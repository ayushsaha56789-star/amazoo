import type { Browser, Page } from '@playwright/test';

import { ADMIN, asSampleOwner } from './admin';
import { addMug, newNumber, order, restock, useCode } from './buying';
import { bigEnoughToPress, expect, fitsTheScreen, heading, open, test, usableByEverybody } from './test';

// a wrong code and an address that cannot be one are answered with a no
test.use({ expected: /status of 422/ });

const emailPart = (page: Page) => page.getByRole('region', { name: 'Email', exact: true });
const mailbox = (page: Page) => page.getByRole('complementary', { name: 'Test mailbox' });
const addressBox = (page: Page) => page.getByRole('textbox', { name: 'Email address' });
const codeBox = (page: Page) => page.getByRole('textbox', { name: 'The code from the email' });
/** An address of its own for every shopper, at a domain that is kept for examples. */
const newAddress = () => `shopper${Math.floor(Math.random() * 1e9)}@example.com`;

/** Usable with a screen reader and by touch, and nothing sticks out of a small screen. */
async function fine(page: Page): Promise<void> {
  await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }));
  await usableByEverybody(page);
  await bigEnoughToPress(page);
  await fitsTheScreen(page);
}

/** Signs in on the account page, with the code from the test inbox. */
async function signIn(page: Page, number: string): Promise<void> {
  await open(page, '/account');
  await page.getByRole('textbox', { name: 'Mobile number' }).fill(number);
  await page.getByRole('button', { name: 'Send code' }).click();
  await useCode(page).click();
  await expect(heading(page)).toHaveText('Your account');
}

/** A browser of its own, for a guest or for the staff. */
async function another(browser: Browser, url: string): Promise<{ page: Page; close: () => Promise<void> }> {
  const context = await browser.newContext({ baseURL: url, locale: 'en-IN', timezoneId: 'Asia/Kolkata' });
  return { page: await context.newPage(), close: () => context.close() };
}

test('a shopper adds an email address with the code sent to it, and gets what is texted by email too', async ({
  page,
  browser,
}) => {
  test.slow();
  const number = newNumber();
  const address = newAddress();
  await signIn(page, number);

  // the address is read without spaces around it and in small letters; a code goes to it
  await expect(emailPart(page)).toContainText('We email you what we text you');
  await addressBox(page).fill(`  ${address.toUpperCase()} `);
  await emailPart(page).getByRole('button', { name: 'Send code' }).click();
  await expect(emailPart(page).getByText(address, { exact: true })).toBeVisible();
  await expect(codeBox(page)).toBeFocused();
  const sent = mailbox(page).getByText(/^\d{6} is your .+ code to confirm your email address\./);
  await expect(sent).toBeVisible();
  await fine(page);

  // a wrong code is said at its box, and the right one keeps the address
  const code = /\d{6}/.exec((await sent.textContent()) ?? '')![0];
  await codeBox(page).fill(`${(Number(code[0]) + 1) % 10}${code.slice(1)}`);
  await expect(codeBox(page)).toHaveAccessibleDescription('That code is not right. 4 tries left.');
  await mailbox(page).getByRole('button', { name: 'Use this code' }).click();
  await expect(page.getByText('Your email address is added.', { exact: false })).toBeVisible();
  await expect(emailPart(page)).toContainText(`We email you a copy of our texts at ${address}.`);
  await expect(emailPart(page).getByRole('heading', { name: 'Email' })).toBeFocused();

  // an order, even one placed as a guest with the number, is emailed as well as texted
  const guest = await another(browser, 'http://localhost:4200');
  let mug = 0;
  try {
    mug = await addMug(guest.page);
    await open(guest.page, '/checkout');
    const placed = await order(guest.page, number);
    await open(page, '/account');
    await expect(mailbox(page).getByText(`Your order ${placed}`, { exact: false })).toBeVisible();
    await expect(mailbox(page).getByText(`order ${placed} is placed.`, { exact: false })).toBeVisible();
    await expect(mailbox(page).getByText('To stop these emails, remove the address', { exact: false })).toBeVisible();
  } finally {
    await guest.close();
    if (mug) await restock(browser, mug);
  }
  await fine(page);

  // a text when something is back comes with an email too, and the words say so
  await open(page, '/p/cotton-kurta?colour=Yellow&size=XL');
  await page.getByRole('button', { name: 'Tell me when it is back' }).click();
  const sheet = page.getByRole('dialog', { name: 'Tell me when it is back' });
  await expect(sheet).toContainText(
    `We will send one text to the number ending ${number.slice(-2)}, and one email to the address on your account, when`,
  );
  await expect(sheet.getByRole('button', { name: 'Yes, tell me once' })).toBeVisible();
  await sheet.getByRole('button', { name: 'No, thank you' }).click();

  // the staff see the email among the texts to the number, with the code hidden
  const staff = await another(browser, ADMIN);
  try {
    await asSampleOwner(staff.page);
    await open(staff.page, `${ADMIN}/complaints`);
    await staff.page.getByRole('textbox', { name: 'Mobile number', exact: true }).fill(number);
    await staff.page.getByRole('button', { name: 'Show what was sent' }).click();
    const said = staff.page.getByRole('list', { name: 'Texts and emails' });
    await expect(said).toContainText(`Email to ${address}`);
    await expect(said).toContainText('••••••');
    await expect(said).not.toContainText(code);
  } finally {
    await staff.close();
  }

  // removing the address stops the emails
  await open(page, '/account');
  await emailPart(page).getByRole('button', { name: 'Remove' }).click();
  await expect(page.getByText('The address is removed. No more emails go to it.')).toBeVisible();
  await expect(addressBox(page)).toBeVisible();
  await expect(mailbox(page)).toHaveCount(0);
});

test('what cannot be an address is said at its box, and another address waits for its own code', async ({ page }) => {
  await signIn(page, newNumber());
  const send = emailPart(page).getByRole('button', { name: 'Send code' });

  await send.click();
  await expect(addressBox(page)).toBeFocused();
  await expect(addressBox(page)).toHaveAccessibleDescription(/^Please type your email address\./);
  await addressBox(page).fill('name at example dot com');
  await send.click();
  await expect(addressBox(page)).toHaveAccessibleDescription(/^Type an email address, such as name@example\.com\./);
  await fine(page);

  // the first address is kept; another one is only taken with the code sent to it, and until then the first stays
  const first = newAddress();
  await addressBox(page).fill(first);
  await send.click();
  await mailbox(page).getByRole('button', { name: 'Use this code' }).click();
  await expect(emailPart(page)).toContainText(`We email you a copy of our texts at ${first}.`);
  await emailPart(page).getByRole('button', { name: 'Use another address' }).click();
  await expect(addressBox(page)).toBeFocused();
  await addressBox(page).fill(newAddress());
  await emailPart(page).getByRole('button', { name: 'Send code' }).click();
  await expect(codeBox(page)).toBeFocused();
  await emailPart(page).getByRole('button', { name: 'Change address' }).click();
  await emailPart(page).getByRole('button', { name: `Keep ${first}` }).click();
  await expect(emailPart(page)).toContainText(`We email you a copy of our texts at ${first}.`);
  await fine(page);
});
