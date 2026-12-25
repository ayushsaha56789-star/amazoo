import type { Page } from '@playwright/test';

import { ADMIN, asSampleOwner } from './admin';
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
const region = (page: Page, name: string) => page.getByRole('region', { name, exact: true });

const TEST = 'A test of the emails about problems';
/** The test, in one of the lists of the page. */
const theTest = (page: Page, list: string) =>
  region(page, list)
    .getByRole('listitem')
    .filter({ has: page.getByText(TEST, { exact: true }) });

test.describe('the problems of the server', () => {
  // a second test email within a minute is refused
  test.use({ expected: /\b422\b/ });

  test('are counted on the overview of an owner, and shown with who hears of them', async ({ page }) => {
    await asSampleOwner(page);
    await open(page, `${ADMIN}/`);
    await expect(heading(page)).toHaveText('Overview');
    const tile = page.locator('.tiles > div').filter({ has: page.locator('dt', { hasText: 'Open problems' }) });
    // the shop on a laptop may have problems of its own: only that they are counted
    await expect(tile.locator('dd.big')).toHaveText(/^\d+$/);
    await fine(page);

    await tile.getByRole('link', { name: 'See the problems' }).click();
    await expect(heading(page)).toHaveText('Problems');
    await expect(page).toHaveTitle('Problems · Admin');
    await expect(page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Problems' })).toHaveAttribute(
      'aria-current',
      'page',
    );
    await expect(region(page, 'Open').getByRole('heading', { name: 'Open' })).toBeVisible();
    const who = region(page, 'Who hears of problems');
    await expect(who).toContainText('Emails about problems go to the owners:');
    await expect(who).toContainText('This shop runs for tests, so no email leaves');
    await expect(who.getByRole('button', { name: 'Send a test email' })).toBeEnabled();
    await expect(region(page, 'Test mailbox')).toBeVisible();
    await fine(page);
  });

  test('send the owners a test email, which shows in the test mailbox, and is marked as dealt with', async ({
    page,
  }, info) => {
    // one test email a minute for the whole shop: the laptop sends it, and the phone would only wait
    test.skip(info.project.use.isMobile === true, 'one test email a minute for the whole shop');
    // a run of a moment ago makes this one wait until the minute is over
    test.setTimeout(150_000);
    await asSampleOwner(page);
    await open(page, `${ADMIN}/problems`);
    await expect(heading(page)).toHaveText('Problems');
    const who = region(page, 'Who hears of problems');
    const send = who.getByRole('button', { name: 'Send a test email' });
    const sent = bar(page).getByText('The test email is in the test mailbox on this page.');
    await expect(async () => {
      await send.click();
      await expect(sent).toBeVisible({ timeout: 5_000 });
    }).toPass({ timeout: 90_000, intervals: [10_000] });

    // a second one right after is refused, and says why
    await send.click();
    await expect(who.getByRole('alert')).toHaveText(
      'A test email went less than a minute ago. Please look in your mailbox, and try again in a moment.',
    );

    // the email, as it would arrive
    const mail = region(page, 'Test mailbox')
      .getByRole('listitem')
      .filter({ hasText: 'a test of the emails about problems' })
      .first();
    await expect(mail).toContainText('Nothing is wrong.');

    // the test is open, as a problem would be, with its details for whoever looks after the server
    const opened = theTest(page, 'Open');
    await expect(opened.locator('.kind')).toHaveText('Test');
    await expect(opened).toContainText('The Problems page of the admin');
    await expect(opened).toContainText('The owners were emailed on');
    await page.evaluate(() => {
      const copied: string[] = ((window as unknown as { copied: string[] }).copied = []);
      Object.defineProperty(navigator, 'clipboard', {
        configurable: true,
        value: { writeText: async (text: string) => void copied.push(text) },
      });
    });
    await opened.getByText('Details for whoever looks after the server').click();
    await expect(opened.locator('pre')).toHaveText('An owner asked for this test. Nothing is wrong.');
    await opened.getByRole('button', { name: `Copy the details of ${TEST}` }).click();
    await expect(bar(page)).toContainText('The details are copied.');
    const copied = await page.evaluate(() => (window as unknown as { copied: string[] }).copied);
    expect(copied).toHaveLength(1);
    expect(copied[0]).toMatch(
      /^Test: A test of the emails about problems\nThe Problems page of the admin\nHappened .+\n\nAn owner asked for this test\. Nothing is wrong\.$/,
    );
    await fine(page);

    // dealt with: it moves to the list below, and the focus to the list it left
    await opened.getByRole('button', { name: `Mark as dealt with: ${TEST}` }).click();
    await expect(bar(page)).toContainText(`“${TEST}” is marked as dealt with.`);
    await expect(page.getByRole('heading', { name: 'Open', exact: true })).toBeFocused();
    await expect(theTest(page, 'Open')).toHaveCount(0);
    await expect(theTest(page, 'Dealt with in the last 30 days')).toContainText('Dealt with on');
    await fine(page);
  });
});

const FAILURE = 'a test of the reports of failures in pages';

test.describe('a failure in a page of the shop', () => {
  // the failure is shown where Angular shows it, as on the screen of any shopper
  test.use({ expected: new RegExp(FAILURE) });

  test('is told to the server, and shown to the owners as a problem of a page', async ({ page }, info) => {
    // one problem for the whole shop: the laptop tells of it, and the phone would only find it again
    test.skip(info.project.use.isMobile === true, 'one problem for the whole shop');
    // the watch writes down what it heard every 15 seconds
    test.setTimeout(90_000);
    // a file of the shop that fails, as one of a new build could; at the same place each time, so the same problem
    await page.route('**/chunk-TESTTEST.js', (route) =>
      route.fulfill({
        contentType: 'text/javascript',
        body: `setTimeout(function fail() { throw new TypeError('${FAILURE}'); });`,
      }),
    );
    await open(page, '/cart');
    const told = page.waitForRequest((r) => r.url().endsWith('/api/shop/page-error') && r.method() === 'POST');
    await page.addScriptTag({ url: '/chunk-TESTTEST.js' });
    // only the failure, the pattern of the page and the places in the files of the shop
    expect((await told).postDataJSON()).toEqual({
      what: `TypeError: ${FAILURE}`,
      where: '/cart',
      lines: expect.stringMatching(/^\/chunk-TESTTEST\.js:1:\d+$/),
      made: false,
    });

    await asSampleOwner(page);
    const opened = region(page, 'Open').getByRole('listitem').filter({ hasText: FAILURE });
    await expect(async () => {
      await open(page, `${ADMIN}/problems`);
      await expect(opened).toHaveCount(1, { timeout: 1_000 });
    }).toPass({ timeout: 60_000, intervals: [3_000] });
    await expect(heading(page)).toHaveText('Problems');
    await expect(opened.locator('.kind')).toHaveText('Page');
    await expect(opened.locator('.kind')).toHaveClass(/\berr\b/);
    await expect(opened.getByRole('heading', { level: 3 })).toHaveText('TypeError in a page');
    await expect(opened.locator('.place')).toHaveText("Page /cart, in a shopper's browser");
    await opened.getByText('Details for whoever looks after the server').click();
    await expect(opened.locator('pre')).toHaveText(
      new RegExp(`^TypeError: ${FAILURE}\\n {4}at /chunk-TESTTEST\\.js:1:\\d+$`),
    );
    await fine(page);

    // dealt with; the next run opens it again
    await opened.getByRole('button', { name: 'Mark as dealt with: TypeError in a page' }).click();
    await expect(bar(page)).toContainText('“TypeError in a page” is marked as dealt with.');
    await expect(opened).toHaveCount(0);
    await fine(page);
  });
});
