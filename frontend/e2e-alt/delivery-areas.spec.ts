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

const AREAS = `${ADMIN}/api/admin/delivery-areas`;

interface Areas {
  areas: { prefix: string; place: string; extraDays: number }[];
  missing: { prefix: string; place: string; extraDays: number }[];
}

/** The admin API as the person signed in on this page: the key against forged requests comes from its cookie. */
async function ask(page: Page, method: 'GET' | 'DELETE', url: string): Promise<Areas> {
  const key = (await page.context().cookies(ADMIN)).find((c) => c.name === 'XSRF-TOKEN')?.value ?? '';
  const answer = await page.request.fetch(url, { method, headers: { 'x-xsrf-token': decodeURIComponent(key) } });
  expect(answer.ok(), await answer.text()).toBe(true);
  return (await answer.json()) as Areas;
}

/** Takes the area of the test away if it is there, also after a run that stopped on the way. */
async function tidy(page: Page, prefix: string): Promise<void> {
  const { areas } = await ask(page, 'GET', AREAS);
  if (areas.some((a) => a.prefix === prefix)) await ask(page, 'DELETE', `${AREAS}/${prefix}`);
}

test('owners say where the shop delivers, and the shop follows at once', async ({ page }, info) => {
  // each screen a town of its own, as both run at once. Never a region, nor Pune: other tests need 411001 undelivered
  const prefix = info.project.use.isMobile ? '799101' : '799102';
  await asSampleOwner(page);
  await tidy(page, prefix);
  try {
    await open(page, `${ADMIN}/delivery`);
    await expect(heading(page)).toHaveText('Where we deliver');
    await expect(page).toHaveTitle('Where we deliver · Admin');
    await expect(page.getByText('Asking the server.')).toHaveCount(0);
    await fine(page);

    // the longest start that fits counts, as at the checkout
    const trying = page.getByRole('form', { name: 'Try a PIN code' });
    const pin = trying.getByLabel('PIN code');
    const answer = page.locator('#answer');
    await pin.fill('5600');
    await trying.getByRole('button', { name: 'Check it' }).click();
    await expect(trying.getByText('A PIN code has 6 digits.')).toBeVisible();
    await expect(pin).toBeFocused();
    await pin.fill('560001');
    await pin.press('Enter');
    await expect(answer).toHaveText('We deliver to 560001: it is in Bengaluru, with no extra days.');
    await pin.fill('411001');
    await pin.press('Enter');
    await expect(answer).toHaveText('We do not deliver to 411001 yet.');
    await pin.fill(prefix);
    await pin.press('Enter');
    await expect(answer).toHaveText(`We do not deliver to ${prefix} yet.`);

    // a town of its own, tidied as people read it
    const adding = page.getByRole('form', { name: 'Add an area' });
    const digits = adding.getByLabel('First digits of the PIN codes');
    const days = adding.getByLabel('Extra working days');
    await expect(days).toHaveValue('0');
    await digits.fill(`${prefix.slice(0, 3)} ${prefix.slice(3)}`);
    await adding.getByLabel('Place').fill('  Zq   town ');
    await days.fill('2');
    await adding.getByRole('button', { name: 'Add the area' }).click();
    await expect(bar(page)).toContainText('Added the area “Zq town”.');
    // what was tried follows the list
    await expect(answer).toHaveText(`We deliver to ${prefix}: it is in Zq town, with 2 extra working days.`);
    // found by its own id: while it asks whether to remove it, the row says no "PIN codes that start with"
    const row = page.locator(`#area-${prefix}`);
    await expect(row).toContainText('Zq town');
    await expect(row).toContainText(`PIN codes that start with ${prefix}, with 2 extra working days`);
    await expect(digits).toHaveValue('');
    await expect(days).toHaveValue('0');

    // the same start twice, and the Army Postal Service, are refused at once, with what to do instead
    await digits.fill(prefix);
    await adding.getByLabel('Place').fill('Zq other');
    await adding.getByRole('button', { name: 'Add the area' }).click();
    await expect(
      adding.getByText(`PIN codes that start with ${prefix} are in the list already, as Zq town: change that one.`),
    ).toBeVisible();
    await expect(digits).toBeFocused();
    await digits.fill('90');
    await adding.getByRole('button', { name: 'Add the area' }).click();
    await expect(
      adding.getByText('PIN codes that start with 9 are of the Army Postal Service, which couriers do not reach.'),
    ).toBeVisible();
    await fine(page);

    // the place and the days change, the digits stay
    await row.getByRole('button', { name: `Change the area ${prefix}` }).click();
    const changing = page.getByRole('form', { name: `Change the area ${prefix}` });
    await expect(changing.getByLabel('Place')).toBeFocused();
    await changing.getByLabel('Place').fill('Zq city');
    await changing.getByLabel('Extra working days').fill('31');
    await changing.getByRole('button', { name: 'Save the area' }).click();
    await expect(changing.getByText('The extra days are a whole number from 0 to 30.')).toBeVisible();
    await changing.getByLabel('Extra working days').fill('4');
    await changing.getByRole('button', { name: 'Save the area' }).click();
    await expect(bar(page)).toContainText('The area is saved.');
    await expect(page.getByRole('button', { name: `Change the area ${prefix}` })).toBeFocused();
    await expect(row).toContainText('Zq city');
    await expect(row).toContainText(`PIN codes that start with ${prefix}, with 4 extra working days`);

    // the shop knows it at once
    await open(page, '/p/cotton-kurta');
    const box = page.locator('shop-pin-box');
    await box.getByRole('button', { name: 'Change' }).click();
    await box.getByLabel('PIN code').fill(prefix);
    await box.getByLabel('PIN code').press('Enter');
    await expect(box).toContainText(`Zq city ${prefix}`);

    // all of India asks first and says what it adds. The tests never say yes: other tests need Pune undelivered
    await open(page, `${ADMIN}/delivery`);
    const { missing } = await ask(page, 'GET', AREAS);
    expect(missing.map((r) => r.prefix)).toContain('4');
    const all = page.getByRole('button', { name: 'Deliver to all of India' });
    await all.click();
    await expect(page.locator('#sure-all')).toBeFocused();
    await expect(page.locator('#sure-all')).toHaveText('Yes, deliver there');
    const regions = `${missing.length} more region${missing.length === 1 ? '' : 's'}`;
    await expect(page.getByText(`Deliver to ${regions}? Shoppers there can then order.`)).toBeVisible();
    await expect(page.getByRole('listitem').filter({ hasText: 'West and Central India' })).toContainText(
      '3 extra working days',
    );
    await fine(page);
    await page.getByRole('button', { name: 'Not now' }).click();
    await expect(all).toBeFocused();

    // removed, after a question; what was tried follows
    await pin.fill(prefix);
    await pin.press('Enter');
    await expect(answer).toHaveText(`We deliver to ${prefix}: it is in Zq city, with 4 extra working days.`);
    await row.getByRole('button', { name: `Remove the area ${prefix}` }).click();
    await expect(page.locator('#sure')).toBeFocused();
    await expect(row).toContainText(`Remove the area ${prefix}, Zq city?`);
    await page.locator('#sure').click();
    await expect(bar(page)).toContainText('Removed the area “Zq city”.');
    await expect(row).toHaveCount(0);
    await expect(page.getByRole('heading', { name: 'The areas' })).toBeFocused();
    await expect(answer).toHaveText(`We do not deliver to ${prefix} yet.`);
    await fine(page);

    // the log says who did what
    await open(page, `${ADMIN}/log`);
    await expect(
      page.getByText(`Removed the delivery area “Zq city”: PIN codes that start with ${prefix}.`).first(),
    ).toBeVisible();
  } finally {
    // a trouble here must not hide the first one
    await tidy(page, prefix).catch((e: unknown) => console.error(`The area ${prefix} was not taken away:`, e));
  }
});
