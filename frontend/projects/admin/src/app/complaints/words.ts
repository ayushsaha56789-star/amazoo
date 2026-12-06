import type { ComplaintFile, ComplaintLine, SentText } from 'ui';

import { count } from '../catalogue/words';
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

/** Why a text or an email went to a shopper, as the outbox writes it. */
const TEXT_NAMES: Readonly<Record<string, string>> = {
  'sign-in': 'Sign-in code',
  order: 'Order',
  complaint: 'Complaint',
  'back-in-stock': 'Back in stock',
  'price-alert': 'Price came down',
  email: 'Email address code',
};

/** "Sign-in code", or the word of the outbox for one that is not named here. */
export const textName = (purpose: string): string => TEXT_NAMES[purpose] ?? purpose;

/** "Text", or "Email to name@example.com": how a message went. */
export const sentBy = (sent: SentText): string => (sent.email ? `Email to ${sent.email}` : 'Text');

/** Where a message is on its way: "Sent", "Waiting to be sent", "Not sent." and why, or only in the test inbox. */
export function sentState(sent: Pick<SentText, 'state' | 'trouble'>): string {
  switch (sent.state) {
    case 'SENT':
      return 'Sent';
    case 'WAITING':
      return sent.trouble ? `Waiting to be sent again. ${sent.trouble}` : 'Waiting to be sent';
    case 'NOT_SENT':
      return sent.trouble ? `Not sent. ${sent.trouble}` : 'Not sent';
    case 'TEST_INBOX':
      return 'Only in the test inbox: a test shop sends nothing';
  }
}

/** "3 texts and 1 email", "1 text", or "Nothing": what went to a mobile number. */
export function sentCount(sent: readonly SentText[]): string {
  const emails = sent.filter((s) => s.email).length;
  const texts = sent.length - emails;
  const said = [texts ? count(texts, 'text') : '', emails ? count(emails, 'email') : ''].filter(Boolean);
  return said.length ? said.join(' and ') : 'Nothing';
}

/** The next deadline of the shop, in words: "Answer by 4 Dec 2026, 3:45 pm". Nothing for a closed one. */
export function deadline(c: Pick<ComplaintLine, 'state' | 'due'>): string {
  if (!c.due) return '';
  return `${c.state === 'NEW' ? 'Answer' : 'Resolve'} by ${when(c.due)}`;
}
