import type { ComplaintPage } from 'ui';

import { onDay, today } from '../orders/when';

export type About = ComplaintPage['about'];
export type Progress = ComplaintPage['state'];

/** What a complaint can be about, as the shopper chooses it. */
export const ABOUTS: readonly (readonly [About, string])[] = [
  ['DELIVERY', 'Delivery'],
  ['PRODUCT', 'A product'],
  ['RETURN', 'A return'],
  ['MONEY', 'Money'],
  ['OTHER', 'Something else'],
];

/** "A product". */
export const ABOUT = Object.fromEntries(ABOUTS) as Readonly<Record<About, string>>;

/** Where a complaint is, in a few words. */
export const PROGRESS: Readonly<Record<Progress, string>> = {
  NEW: 'Waiting for our answer',
  ANSWERED: 'Answered',
  CLOSED: 'Resolved',
};

/** "About a product". */
export function about(a: About): string {
  return `About ${ABOUT[a].toLowerCase()}`;
}

/** "Friday, 6 December": the day in India of a moment, as the server writes it. */
export function dayOf(at: string): string {
  return onDay(today(new Date(at)));
}

/** "Friday, 6 December, 4:30 pm": the day and the time in India of a moment. */
export function dayAndTime(at: string): string {
  const time = new Intl.DateTimeFormat('en-IN', { hour: 'numeric', minute: '2-digit', timeZone: 'Asia/Kolkata' });
  return `${dayOf(at)}, ${time.format(new Date(at))}`;
}
