import type { ComplaintFile, ComplaintLine } from 'ui';

import { when } from '../core/time';

/** What a complaint is about, as the shopper chose it. */
export const ABOUT_NAMES: Readonly<Record<ComplaintFile['about'], string>> = {
  DELIVERY: 'Delivery',
  PRODUCT: 'A product',
  RETURN: 'A return',
  MONEY: 'Money',
  OTHER: 'Something else',
};

/** Where a complaint is. */
export const STATE_NAMES: Readonly<Record<ComplaintFile['state'], string>> = {
  NEW: 'Waiting for a first answer',
  ANSWERED: 'Answered',
  CLOSED: 'Closed',
};

/** Why a text went to a phone, as the outbox writes it. */
const TEXT_NAMES: Readonly<Record<string, string>> = {
  'sign-in': 'Sign-in code',
  order: 'Order',
  complaint: 'Complaint',
  'back-in-stock': 'Back in stock',
};

/** "Sign-in code", or the word of the outbox for one that is not named here. */
export const textName = (purpose: string): string => TEXT_NAMES[purpose] ?? purpose;

/** The next deadline of the shop, in words: "Answer by 4 Dec 2026, 3:45 pm". Nothing for a closed one. */
export function deadline(c: Pick<ComplaintLine, 'state' | 'due'>): string {
  if (!c.due) return '';
  return `${c.state === 'NEW' ? 'Answer' : 'Resolve'} by ${when(c.due)}`;
}
