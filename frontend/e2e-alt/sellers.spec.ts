import type { Browser, Page } from '@playwright/test';

import { checkCharacter } from '../projects/shop/src/app/sell/gstin';
import { HI } from '../projects/shop/src/app/words/hi';
import { ADMIN, asSampleOwner, codeFor } from './admin';
import { newNumber, stateBox, useCode } from './buying';
import { bigEnoughToPress, expect, fitsTheScreen, heading, open, test, usableByEverybody } from './test';

// a refusal without a reason is answered with 422, and what a seller may not open with 403
test.use({ expected: /\b(403|422)\b/ });

const mailbox = (page: Page) => page.getByRole('complementary', { name: 'Test mailbox' });
const emailPart = (page: Page) => page.getByRole('region', { name: 'Email', exact: true });
const box = (page: Page, name: string) => page.getByRole('textbox', { name, exact: true });

/** Usable with a screen reader and by touch, and nothing sticks out of a small screen. */
async function fine(page: Page): Promise<void> {
  await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }));
  await usableByEverybody(page);
  await bigEnoughToPress(page);
  await fitsTheScreen(page);
}

/** A browser of its own, for the owner or for the new seller. */
async function another(browser: Browser, url: string): Promise<{ page: Page; close: () => Promise<void> }> {
  const context = await browser.newContext({ baseURL: url, locale: 'en-IN', timezoneId: 'Asia/Kolkata' });
  return { page: await context.newPage(), close: () => context.close() };
}

const LETTERS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ';
const letter = () => LETTERS[Math.floor(Math.random() * 26)];

/** A business made up for the test: its PAN and GSTIN are of the right form, and of no real business. */
function business(project: string) {
  const unique = `${Date.now().toString(36)}${Math.floor(Math.random() * 1e4)}`;
  const pan = `${letter()}${letter()}${letter()}C${letter()}${String(Math.floor(Math.random() * 1e4)).padStart(4, '0')}${letter()}`;
  const first14 = `29${pan}1Z`;
  return {
    shownName: `Test seller ${unique} ${project}`,
    businessName: `Test business ${unique}`,
    contactName: `Test contact ${unique}`,
    email: `seller${unique}@example.com`,
    pan,
    gstin: first14 + checkCharacter(first14),
    wrongGstin: first14 + (checkCharacter(first14) === 'A' ? 'B' : 'A'),
  };
}

/** Signs in on the shop with a new mobile number and confirms an email address with the code sent to it. */
async function shopper(page: Page, email: string): Promise<void> {
  await open(page, '/account');
  await page.getByRole('textbox', { name: 'Mobile number' }).fill(newNumber());
  await page.getByRole('button', { name: 'Send code' }).click();
  await useCode(page).click();
  await expect(heading(page)).toHaveText('Your account');
  await page.getByRole('textbox', { name: 'Email address' }).fill(email);
  await emailPart(page).getByRole('button', { name: 'Send code' }).click();
  await expect(page.getByRole('textbox', { name: 'The code from the email' })).toBeFocused();
  await mailbox(page).getByRole('button', { name: 'Use this code' }).click();
  await expect(page.getByText('Your email address is added.', { exact: false })).toBeVisible();
}

/** Fills the form of "Sell on …" for this business, registered in Karnataka. */
async function fillIn(page: Page, b: ReturnType<typeof business>): Promise<void> {
  await box(page, 'Name shoppers see').fill(b.shownName);
  await box(page, 'Name of the business, as the GST certificate has it').fill(b.businessName);
  await box(page, 'Name of who we talk to').fill(b.contactName);
  await box(page, 'PAN of the business').fill(b.pan.toLowerCase());
  await box(page, 'GSTIN').fill(b.gstin);
  await box(page, 'Address').fill('Test building, test road');
  await box(page, 'Town or city').fill('Test town');
  await stateBox(page).selectOption('Karnataka');
  await box(page, 'PIN code').fill('560001');
  await box(page, 'Name on the bank account').fill(b.businessName);
  await box(page, 'Account number').fill('000123456789');
  await box(page, 'Account number again').fill('000123456789');
  await box(page, 'IFSC of the branch').fill('TEST0000001');
}

/** The owner opens the waiting application of this business on the admin website. */
async function openAsOwner(browser: Browser, shownName: string) {
  const owner = await another(browser, ADMIN);
  await asSampleOwner(owner.page);
  await open(owner.page, `${ADMIN}/sellers`);
  await expect(heading(owner.page)).toHaveText('Sellers');
  await owner.page.getByRole('button', { name: `Open the application of ${shownName}` }).click();
  await expect(owner.page.getByRole('heading', { level: 2, name: new RegExp(`^${shownName}`) })).toBeVisible();
  // the whole account number is never shown, only its last 4 digits
  await expect(owner.page.getByText('the number ending in 6789')).toBeVisible();
  await expect(owner.page.getByText('000123456789')).toHaveCount(0);
  return owner;
}

test('a business applies, the owner approves, and the seller sees only their own pages, products and orders', async ({
  page,
  browser,
}, info) => {
  test.slow();
  const b = business(info.project.name);

  // signed out, and then without an email address, the page says what comes first
  await open(page, '/sell');
  await expect(heading(page)).toHaveText(/^Sell on /);
  await expect(page.getByText('Please sign in first.')).toBeVisible();
  await fine(page);
  await shopper(page, b.email);
  await open(page, '/sell');
  await expect(page.getByText(`email you at ${b.email}`, { exact: false })).toBeVisible();

  // a GSTIN with a typing mistake is pointed out at its box, before anything is sent
  await fillIn(page, b);
  await box(page, 'GSTIN').fill(b.wrongGstin);
  await page.getByRole('button', { name: 'Send the application' }).click();
  await expect(box(page, 'GSTIN')).toBeFocused();
  await expect(box(page, 'GSTIN')).toHaveAccessibleDescription(/typing mistake/);
  await fine(page);
  await box(page, 'GSTIN').fill(b.gstin);
  await page.getByRole('button', { name: 'Send the application' }).click();
  await expect(page.getByText('Application received')).toBeVisible();
  await expect(heading(page)).toBeFocused();
  await fine(page);
  await open(page, '/sell');
  await expect(page.getByText('Your application is waiting')).toBeVisible();

  // the owner approves, and gets the link to send another way too
  const owner = await openAsOwner(browser, b.shownName);
  let link = '';
  try {
    await fine(owner.page);
    await owner.page.getByRole('button', { name: 'Approve', exact: true }).click();
    await owner.page.getByRole('button', { name: 'Yes, approve' }).click();
    const address = owner.page.locator('.address');
    await expect(address).toHaveText(new RegExp(String.raw`^${ADMIN}/invitation#\S+$`));
    link = (await address.textContent())?.trim() ?? '';
    await expect(owner.page.getByText(`We e-mailed it to ${b.contactName}.`, { exact: false })).toBeVisible();
    // the commission is not set, nor how shoppers reach the seller, so the approved seller sells nothing yet
    await expect(owner.page.getByText('Not selling yet.', { exact: false })).toBeVisible();
    await fine(owner.page);
  } finally {
    await owner.close();
  }
  await open(page, '/sell');
  await expect(page.getByText('Your application was approved')).toBeVisible();

  // the seller sets up the account, and sees only their own page
  const seller = await another(browser, ADMIN);
  try {
    const p = seller.page;
    await open(p, link);
    await expect(heading(p)).toHaveText(`Welcome, ${b.contactName}`);
    await p.getByLabel('Choose a password').fill('quiet river lantern morning');
    await p.getByRole('button', { name: 'Save the password' }).click();
    await expect(heading(p)).toHaveText('Set up the app for the codes');
    const letters = p.locator('.letters');
    await expect(letters).not.toBeEmpty();
    await p.getByLabel('The 6 digits that the app shows now').fill(codeFor((await letters.textContent()) ?? ''));
    await p.getByRole('button', { name: 'Check' }).click();
    await expect(heading(p)).toHaveText('Keep your spare codes');
    await p.getByRole('button', { name: 'Done, I kept them' }).click();
    await expect(heading(p)).toHaveText('Your seller account');
    await expect(p.getByText(`You sell as ${b.shownName}`, { exact: false })).toBeVisible();
    await expect(p.getByText('ending in 6789', { exact: false })).toBeVisible();
    const menu = p.getByRole('navigation', { name: 'Main' });
    await expect(menu.getByRole('link')).toHaveText([
      'Your seller account',
      'Your products',
      'Stock and prices',
      'Your orders',
      'Your payouts',
    ]);
    await fine(p);

    // their own products, none yet, and the shop's products stay closed to them
    await menu.getByRole('link', { name: 'Your products' }).click();
    await expect(heading(p)).toHaveText('Your products');
    await expect(p).toHaveURL(`${ADMIN}/seller/products`);
    await expect(p.getByRole('link', { name: 'Add a product' })).toBeVisible();
    await fine(p);
    expect((await p.request.get(`${ADMIN}/api/seller/products`)).status()).toBe(200);
    expect((await p.request.get(`${ADMIN}/api/admin/products`)).status()).toBe(403);
    await menu.getByRole('link', { name: 'Stock and prices' }).click();
    await expect(heading(p)).toHaveText('Stock and prices');
    await fine(p);
    // the orders that hold their things, none yet
    await menu.getByRole('link', { name: 'Your orders' }).click();
    await expect(heading(p)).toHaveText('Your orders');
    await expect(p.getByText('No orders with your things yet.')).toBeVisible();
    await fine(p);
    // what the shop paid them, nothing yet, and the shop's payouts stay closed to them
    await menu.getByRole('link', { name: 'Your payouts' }).click();
    await expect(heading(p)).toHaveText('Your payouts');
    await expect(p.getByText('No payout yet.')).toBeVisible();
    await fine(p);
    expect((await p.request.get(`${ADMIN}/api/admin/payouts`)).status()).toBe(403);

    // nothing of theirs is on sale before they write how shoppers reach them, which the shop then shows
    await menu.getByRole('link', { name: 'Your seller account' }).click();
    await expect(heading(p)).toHaveText('Your seller account');
    const waiting = p.getByText('Please write below how shoppers reach you.', { exact: false });
    await expect(waiting).toBeVisible();
    // a new seller has no stars yet: buyers give them once something came
    await expect(p.getByText('No buyer has rated you yet.', { exact: false })).toBeVisible();
    const contact = p.getByRole('region', { name: 'How shoppers reach you' });
    const phone = contact.getByRole('textbox', { name: 'Customer care phone' });
    await phone.fill('12345');
    await contact.getByRole('button', { name: 'Save how shoppers reach you' }).click();
    await expect(phone).toHaveAccessibleDescription(/a phone number of India/);
    await fine(p);
    await phone.fill('98765 43210');
    await contact.getByRole('textbox', { name: 'Customer care email' }).fill('care@test.invalid');
    await contact.getByRole('textbox', { name: 'Grievance officer' }).fill('Test Officer');
    await contact.getByRole('textbox', { name: 'Their designation' }).fill('Owner');
    await contact.getByRole('textbox', { name: 'Their email' }).fill('grievance@test.invalid');
    await contact.getByRole('button', { name: 'Save how shoppers reach you' }).click();
    await expect(p.getByText('How shoppers reach you is saved.')).toBeVisible();
    await expect(waiting).toHaveCount(0);
    await fine(p);

    // every other page of the admin website leads back to theirs, and its server says no
    await open(p, `${ADMIN}/orders`);
    await expect(heading(p)).toHaveText('Your seller account');
    await expect(p).toHaveURL(`${ADMIN}/seller`);
    expect((await p.request.get(`${ADMIN}/api/admin/sellers`)).status()).toBe(403);
    expect((await p.request.get(`${ADMIN}/api/admin/orders`)).status()).toBe(403);
  } finally {
    await seller.close();
  }
});

test('the owner refuses an application with a reason, which the business reads, and may apply again', async ({
  page,
  browser,
}, info) => {
  test.slow();
  const b = business(info.project.name);
  await shopper(page, b.email);
  await open(page, '/sell');
  await fillIn(page, b);
  await page.getByRole('button', { name: 'Send the application' }).click();
  await expect(page.getByText('Application received')).toBeVisible();

  // a reason is needed
  const owner = await openAsOwner(browser, b.shownName);
  try {
    const why = owner.page.getByLabel('Why? The applicant reads it');
    await owner.page.getByRole('button', { name: 'Refuse the application' }).click();
    await expect(why).toBeFocused();
    await why.fill('The GSTIN is not of this business on the GST portal.');
    await owner.page.getByRole('button', { name: 'Refuse the application' }).click();
    await expect(owner.page.getByRole('heading', { level: 2, name: new RegExp(`^${b.shownName}`) })).toContainText(
      'Refused',
    );
    await expect(owner.page.getByText('The GSTIN is not of this business on the GST portal.')).toBeVisible();
    await fine(owner.page);
  } finally {
    await owner.close();
  }

  await open(page, '/sell');
  const past = page.getByRole('region', { name: 'Your applications' });
  await expect(past).toContainText(b.shownName);
  await expect(past).toContainText('Not approved');
  await expect(past).toContainText('The GSTIN is not of this business on the GST portal.');
  await expect(page.getByRole('button', { name: 'Send the application' })).toBeVisible();
  await fine(page);
});

test('a business that chose Hindi finds "Sell on …" at the foot of the page, and reads it in Hindi', async ({ page }) => {
  await open(page, '/');
  const footer = page.getByRole('contentinfo');
  await Promise.all([
    page.waitForEvent('load'),
    footer.getByRole('group', { name: 'Language' }).getByRole('button', { name: 'हिंदी' }).click(),
  ]);
  const sell = HI['Sell on {shop}'].replace('{shop} ', '');
  await footer.getByRole('link', { name: sell }).click();
  await expect(page).toHaveURL(/\/sell$/);
  await expect(heading(page)).toContainText(sell);
  await expect(page).toHaveTitle(new RegExp(sell));
  await expect(page.getByText(HI['Please sign in first.'])).toBeVisible();
  await expect(page.getByText(HI['We know sellers by their mobile number, as we know shoppers.'])).toBeVisible();
  await fine(page);
});

test('the owner finds the payouts to sellers, with no rate written in the code', async ({ page }) => {
  await asSampleOwner(page);
  await open(page, `${ADMIN}/payouts`);
  await expect(heading(page)).toHaveText('Payouts to sellers');
  await expect(page.getByRole('heading', { name: 'Due today' })).toBeVisible();
  const taxes = page.getByRole('form', { name: 'The tax rates' });
  const tcs = taxes.getByRole('textbox', { name: 'TCS, in percent' });
  await expect(tcs).toBeVisible();
  // a percent is below 100, with at most 2 digits after the point, and the page says so at the box
  await tcs.fill('100');
  await taxes.getByRole('button', { name: 'Save the rates' }).click();
  await expect(tcs).toHaveAccessibleDescription(/a percent from 0 to 99.99/);
  await fine(page);
});

test.describe('the page of a seller', () => {
  test.use({ expected: /\b404\b/});

  test("of a seller the shop does not know says so; the shop's own products lead to the help page", async ({ page }) => {
    const answer = await page.goto('/seller/999999999');
    expect(answer?.status()).toBe(404);
    await expect(heading(page)).toHaveText('This seller is not here');
    await fine(page);

    await open(page, '/p/chai-mug-320-ml');
    const by = page.locator('shop-sold-by');
    await expect(by).toContainText('Sold by:');
    await by.getByRole('link').click();
    await expect(page).toHaveURL(/\/help$/);
    await expect(heading(page)).toHaveText('Help and contact');
  });
});

test('a buyer gives a seller they received something from 1 to 5 stars on "Your reviews", and takes them back', async ({
  page,
}) => {
  // the server's side, with a real delivered order, is in SellerRatingTests: here the page alone, with its answers
  const seller = {
    seller: 999999998,
    name: 'Test seller of stars',
    ordered: new Date().toISOString(),
    stars: null as number | null,
  };
  const sent: string[] = [];
  await page.route('**/api/shop/ratings**', async (route) => {
    const method = route.request().method();
    sent.push(method === 'PUT' ? `PUT ${route.request().postData()}` : method);
    if (method === 'PUT') seller.stars = (route.request().postDataJSON() as { stars: number }).stars;
    if (method === 'DELETE') seller.stars = null;
    await route.fulfill({ json: method === 'PUT' ? seller : [seller] });
  });
  await open(page, '/account');
  await page.getByRole('textbox', { name: 'Mobile number' }).fill(newNumber());
  await page.getByRole('button', { name: 'Send code' }).click();
  await useCode(page).click();
  await expect(heading(page)).toHaveText('Your account');

  await open(page, '/reviews');
  const part = page.getByRole('region', { name: 'Rate the sellers' });
  await expect(part.getByRole('link', { name: seller.name })).toHaveAttribute('href', `/seller/${seller.seller}`);
  const stars = part.getByRole('group', { name: `Your stars for ${seller.name}` });
  const four = stars.getByRole('button', { name: '4 stars' });
  await expect(four).toHaveAttribute('aria-pressed', 'false');
  await expect(part.getByRole('button', { name: `Take back your stars for ${seller.name}` })).toHaveCount(0);
  await four.click();
  await expect(four).toHaveAttribute('aria-pressed', 'true');
  expect(sent).toContain('PUT {"stars":4}');
  await fine(page);

  await part.getByRole('button', { name: `Take back your stars for ${seller.name}` }).click();
  await expect(four).toHaveAttribute('aria-pressed', 'false');
  expect(sent).toContain('DELETE');
});
