import type { ComplaintPage } from 'ui';

import { onDay, today } from '../orders/when';
import { w } from '../words/t';

export type About = ComplaintPage['about'];
export type Progress = ComplaintPage['state'];

/** What a complaint can be about, as the shopper chooses it: shown with | tx. */
export const ABOUTS: readonly (readonly [About, string])[] = [
  ['DELIVERY', w('Delivery')],
  ['PRODUCT', w('A product')],
  ['RETURN', w('A return')],
  ['MONEY', w('Money')],
  ['OTHER', w('Something else')],
];

/** "A product". */
export const ABOUT = Object.fromEntries(ABOUTS) as Readonly<Record<About, string>>;

/** Where a complaint is, in a few words: shown with | tx. */
export const PROGRESS: Readonly<Record<Progress, string>> = {
  NEW: w('Waiting for our answer'),
  ANSWERED: w('Answered'),
  CLOSED: w('Resolved'),
};

/** Each a sentence of its own, as another language may not say "about" in front. */
const ABOUT_LINE: Readonly<Record<About, string>> = {
  DELIVERY: w('About delivery'),
  PRODUCT: w('About a product'),
  RETURN: w('About a return'),
  MONEY: w('About money'),
  OTHER: w('About something else'),
};

/** "About a product". */
export function about(a: About): string {
  return ABOUT_LINE[a];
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
