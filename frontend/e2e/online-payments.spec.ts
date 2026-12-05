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

/** A day in India as a date field writes it, such as 2026-12-04: today, or some days before. */
function indianDay(daysBefore = 0): string {
  const today = new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Kolkata' });
  const [year, month, day] = today.split('-').map(Number);
  return new Date(Date.UTC(year ?? 0, (month ?? 1) - 1, (day ?? 1) - daysBefore)).toISOString().slice(0, 10);
}

/** The day as the page writes it, such as Friday 4 December 2026. */
function shown(day: string): string {
  const parts = new Intl.DateTimeFormat('en-GB', {
    weekday: 'long',
    day: 'numeric',
    month: 'long',
    year: 'numeric',
    timeZone: 'UTC',
  }).formatToParts(new Date(`${day}T00:00:00Z`));
  const part = (type: Intl.DateTimeFormatPartTypes) => parts.find((p) => p.type === type)?.value ?? '';
  return `${part('weekday')} ${part('day')} ${part('month')} ${part('year')}`;
}

/** One line of the facts at the top, such as whether shoppers can pay online. */
const fact = (page: Page, name: string) =>
  page.locator('dl.facts > div').filter({ has: page.locator('dt', { hasText: new RegExp(`^${name}$`) }) }).locator('dd');

test.describe('the money paid online', () => {
  // a day that is not over yet is refused by the server, and the browser notes that answer
  test.use({ expected: /\b422\b/ });

  test('who looks after the money matches a day with the gateway, and a day that is not over is refused', async ({
    page,
  }) => {
    await asSampleOwner(page);
    await open(page, `${ADMIN}/payments`);
    await expect(heading(page)).toHaveText('Online payments');
    await expect(page).toHaveTitle('Online payments · Admin');
    const menu = page.getByRole('navigation', { name: 'Main' });
    await expect(menu.getByRole('link', { name: 'Online payments' })).toHaveAttribute('aria-current', 'page');
    // a laptop pays with the pretend gateway, which moves no money
    await expect(fact(page, 'Paying online')).toHaveText('On');
    await expect(fact(page, 'The gateway')).toHaveText('The pretend gateway: no money moves');
    await fine(page);

    // the field offers yesterday, the last day that is over
    const day = page.getByLabel('The day to match');
    const yesterday = indianDay(1);
    await expect(day).toHaveValue(yesterday);
    await expect(day).toHaveAttribute('max', yesterday);
    const match = page.getByRole('button', { name: 'Match this day' });

    // today is not over yet: said at the field, which takes the focus
    await day.fill(indianDay());
    await match.click();
    await expect(page.getByText('A day can be matched once it is over.')).toBeVisible();
    await expect(day).toHaveAttribute('aria-invalid', 'true');
    await expect(day).toBeFocused();
    await fine(page);

    // yesterday is matched: the bar says what was found, and the day is in the table
    await day.fill(yesterday);
    await match.click();
    await expect(page.locator('ui-message-bar')).toContainText(`Matched ${shown(yesterday)}: `);
    await expect(day).not.toHaveAttribute('aria-invalid');
    const days = page.getByRole('table', { name: 'Days matched' });
    await expect(days.getByRole('rowheader', { name: new RegExp(`^${shown(yesterday)} Matched `) })).toBeVisible();
    // the table slides sideways on a small screen, also with the keys
    await expect(page.getByRole('region', { name: 'The table of the days' })).toHaveAttribute('tabindex', '0');
    await fine(page);
  });
});
