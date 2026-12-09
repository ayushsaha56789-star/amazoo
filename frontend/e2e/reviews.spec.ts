import type { Browser, Locator, Page } from '@playwright/test';

import { ADMIN, asSampleOwner } from './admin';
import { addMug, MUG, newNumber, order, restock, useCode } from './buying';
import { bigEnoughToPress, expect, fitsTheScreen, heading, open, test, usableByEverybody } from './test';

// a hide sent without a reason is answered with a no, and the browser reports the answer
test.use({ expected: /\b422\b/ });

const MUG_PAGE = '/p/chai-mug-320-ml';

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

/** Signs in on the account page, with the code from the test inbox. */
async function signIn(page: Page, number: string): Promise<void> {
  await open(page, '/account');
  await page.getByRole('textbox', { name: 'Mobile number' }).fill(number);
  await page.getByRole('button', { name: 'Send code' }).click();
  await useCode(page).click();
  await expect(heading(page)).toHaveText('Your account');
}

/** The shop packs the order, hands it to the courier, and the courier brings it and collects the cash. */
async function deliver(staff: Page, number: string): Promise<void> {
  const tracking = `SR${Date.now()}${Math.floor(Math.random() * 90 + 10)}`;
  await staff.goto(`${ADMIN}/orders/${number}`);
  await staff.getByRole('button', { name: 'Mark as packed' }).click();
  await staff.getByRole('textbox', { name: 'Parcel number (AWB)' }).fill(tracking);
  await staff.getByRole('button', { name: 'Handed to the courier' }).click();
  await staff.getByRole('button', { name: 'Out for delivery' }).click();
  await staff.getByRole('button', { name: 'Delivered, cash collected' }).click();
  await expect(staff.getByText('Nothing more to do.')).toBeVisible();
}

/** The bar at the bottom that says what just happened. */
const bar = (page: Page) => page.locator('ui-message-bar');

/** The review with this title among those waiting, the longest waiting first, page after page. */
async function waiting(staff: Page, title: string): Promise<Locator> {
  await staff.goto(`${ADMIN}/reviews`);
  await expect(staff.getByRole('heading', { level: 1 })).toHaveText('Reviews');
  const review = staff.getByRole('article').filter({ hasText: title });
  const list = staff.getByRole('list', { name: 'Reviews' });
  for (let page = 1; page < 10; page++) {
    await expect(list).toBeVisible();
    if (await review.count()) break;
    const next = staff.getByRole('link', { name: 'Next page' });
    if (!(await next.count())) break;
    await next.click();
    await expect(staff.getByText(`Page ${page + 1} of`)).toBeVisible();
  }
  await expect(review).toHaveCount(1);
  return review;
}

test('a buyer reviews what came, the shop reads it first, shows it, answers it, and can still not show it', async ({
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
    const { staff } = admin;
    await deliver(staff, number);

    // the buyer signs in with the number of the order, and finds what they can review
    await signIn(page, phone);
    await page.getByRole('link', { name: 'Your reviews' }).click();
    await expect(heading(page)).toHaveText('Your reviews');
    const toWrite = page.getByRole('region', { name: 'Tell others what you think' });
    const line = toWrite.getByRole('listitem').filter({ hasText: MUG });
    await expect(line).toHaveCount(1);
    await fine(page);
    await line.getByRole('link', { name: 'Write a review' }).click();
    await expect(heading(page)).toHaveText('Write a review');

    // a few stars, a title, words and the name to show
    const title = `Strong handle ${Date.now()}`;
    // the star itself is pressed: its radio is there for screen readers and keyboards
    const four = page.getByRole('radio', { name: '4 stars, Good' });
    await page.locator('label', { has: four }).click();
    await expect(four).toBeChecked();
    await page.getByRole('textbox', { name: 'Title. You may leave this out' }).fill(title);
    await page
      .getByRole('textbox', { name: 'Your review. You may leave this out' })
      .fill('Keeps the chai hot.\nThe colour is as in the photo.');
    await page.getByRole('textbox', { name: 'Your name, shown above the review' }).fill('Meera');
    await fine(page);
    await page.getByRole('button', { name: 'Send the review' }).click();
    await expect(bar(page)).toContainText('Thank you. Your review shows once a person of the shop has read it.');
    await expect(page.getByRole('status').filter({ hasText: 'Waiting to be read' })).toBeVisible();
    await expect(heading(page)).toHaveText('Your review');

    // with a photo of what came
    await page.getByLabel('Add photos').setInputFiles('../backend/src/main/resources/sample/media/mug-blue.webp');
    await expect(bar(page)).toContainText('The photo was added. We read it before it shows.');

    // nobody else reads it yet
    await open(page, MUG_PAGE);
    const reviews = page.getByRole('region', { name: 'Reviews from buyers' });
    await expect(reviews.getByRole('heading', { name: 'Reviews from buyers' })).toBeVisible();
    await expect(reviews.getByText(title)).toHaveCount(0);

    // a person of the shop reads it, as it was written, and shows it
    const review = await waiting(staff, title);
    await expect(review).toContainText('Keeps the chai hot.');
    await expect(review).toContainText('By Meera');
    await expect(review).toContainText('Waiting');
    await usableByEverybody(staff);
    await bigEnoughToPress(staff);
    await fitsTheScreen(staff);
    await review.getByRole('button', { name: 'Show it', exact: true }).click();
    await expect(bar(staff)).toContainText('Shown on the page of the product.');
    await expect(review).toContainText('Shown');
    await expect(review.getByRole('button', { name: 'Show it', exact: true })).toHaveCount(0);

    // everybody reads it now, with who wrote it and that they bought it here
    await page.reload();
    const card = reviews.getByRole('listitem').filter({ hasText: title });
    await expect(card).toHaveCount(1);
    await expect(card).toContainText('Bought here');
    await expect(card).toContainText('Meera');
    await expect(card).toContainText('Keeps the chai hot.');

    // its photo opens over the page: a tap on the photo is left to the photo, and a tap beside it closes it
    await card.getByRole('button', { name: 'Photo 1 of 1 by Meera' }).click();
    const viewer = page.getByRole('dialog', { name: 'Photo' });
    await expect(viewer).toBeVisible();
    await page.evaluate(() =>
      document.addEventListener('click', (e) => (document.body.dataset['cancelled'] = String(e.defaultPrevented))),
    );
    await viewer.locator('ui-photo').click();
    await expect(page.locator('body')).toHaveAttribute('data-cancelled', 'false');
    await expect(viewer).toBeVisible();
    await page.mouse.click(4, 4);
    await expect(viewer).toBeHidden();

    // the shop answers under it
    await review.getByText('Answer under the review').click();
    await review.getByRole('textbox', { name: 'The answer, from the shop' }).fill('Thank you, Meera. Enjoy your chai.');
    await review.getByRole('button', { name: 'Keep the answer' }).click();
    await expect(bar(staff)).toContainText('The answer was kept.');
    await expect(review).toContainText('Our answer');

    await page.reload();
    await expect(card).toContainText(/Answer from /);
    await expect(card).toContainText('Thank you, Meera. Enjoy your chai.');

    // not shown only for one of the published reasons, and the reason must be chosen
    await review.getByRole('button', { name: 'Do not show it' }).click();
    await expect(review).toContainText('Please choose why the review is not shown.');
    await review.getByRole('combobox', { name: 'Why it does not show' }).selectOption('PERSONAL');
    await review.getByRole('button', { name: 'Do not show it' }).click();
    await expect(bar(staff)).toContainText('Not shown. The shopper reads why with their reviews.');
    await expect(review).toContainText('Not shown');
    await expect(review.getByRole('button', { name: 'Change why' })).toBeVisible();

    // it is gone from the page of the product, and its writer reads why
    await page.reload();
    await expect(reviews.getByRole('heading', { name: 'Reviews from buyers' })).toBeVisible();
    await expect(reviews.getByText(title)).toHaveCount(0);
    await open(page, '/reviews');
    const written = page.getByRole('region', { name: 'Written by you' });
    const mine = written.getByRole('listitem').filter({ hasText: title });
    await expect(mine).toContainText('Not shown');
    await expect(mine).toContainText('It shows personal details, such as a phone number, an address or an email.');
    await fine(page);

    // the writer deletes it, and may write another
    await mine.getByRole('link', { name: /^Change the review of / }).click();
    await expect(heading(page)).toHaveText('Your review');
    await page.getByRole('button', { name: 'Delete', exact: true }).click();
    await page.getByRole('button', { name: 'Delete it' }).click();
    await expect(bar(page)).toContainText('Your review was deleted, with its photos.');
    await expect(heading(page)).toHaveText('Your reviews');
    await expect(written.getByText(title)).toHaveCount(0);
    await expect(toWrite).toContainText(MUG);

    // and the shop no longer has it among those not shown
    await staff.goto(`${ADMIN}/reviews?which=hidden`);
    await expect(staff.getByText(/: the latest read first\.$|^No reviews were kept from showing\.$/)).toBeVisible();
    await expect(staff.getByRole('article').filter({ hasText: title })).toHaveCount(0);
  } finally {
    await admin.close();
    await restock(browser, mug);
  }
});
