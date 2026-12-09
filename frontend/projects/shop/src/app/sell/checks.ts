/**
 * The checks of the page "Sell on …", the same as the server's and with its words, so a mistake shows at once: the
 * server checks everything again. Each takes what was typed and says what is wrong with it, or nothing, in English:
 * the page shows it with | tx, in Hindi when that was chosen.
 */
import { fill } from 'ui';

import { w } from '../words/t';
import { checkCharacter } from './gstin';

export { checkCharacter };

/** A state and the first 2 digits of the GSTINs registered in it, as the server lists them. */
export interface GstState {
  name: string;
  code: string;
}

/** What the form has, as typed. */
export interface Typed {
  shownName: string;
  businessName: string;
  contactName: string;
  pan: string;
  gstin: string;
  address: string;
  town: string;
  state: string;
  pin: string;
  holder: string;
  account: string;
  accountAgain: string;
  ifsc: string;
}

/** The 4th letter says who holds it: a company (C), a person (P), a firm (F) and so on. */
const PAN = /^[A-Z]{3}[ABCFGHJLPT][A-Z][0-9]{4}[A-Z]$/;
const GSTIN = /^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$/;
const IFSC = /^[A-Z]{4}0[A-Z0-9]{6}$/;
const ACCOUNT = /^[0-9]{9,18}$/;
const PIN = /^[1-9][0-9]{5}$/;
const WEB = /(:\/\/|www\.|@|\.(com|in|net|org|co|io|me|info|biz|xyz|app|shop|store|link|ly)\b)/i;
const PHONE = /\p{Nd}(?:[ .-]?\p{Nd}){8,}/u;

/** Without spaces, and letters as capitals: as the server keeps it. */
export const bare = (typed: string): string => typed.replace(/\s+/g, '');
const big = (typed: string): string => bare(typed).toUpperCase();

export function panSaid(typed: string): string {
  const pan = big(typed);
  if (!pan) return w('Please type the PAN of the business.');
  if (!/^[A-Z]{5}[0-9]{4}[A-Z]$/.test(pan)) {
    return w('A PAN has 10 characters: 5 letters, 4 digits and a letter. The PAN card shows it.');
  }
  return PAN.test(pan) ? '' : w('This is no PAN: its 4th letter is one of A, B, C, F, G, H, J, L, P and T.');
}

/** The GSTIN of the business: of its PAN, when that is right, and registered in the state the courier picks up from. */
export function gstinSaid(typed: string, panTyped: string, state: string, states: readonly GstState[]): string {
  const gstin = big(typed);
  if (!gstin) return w('Please type the GSTIN of the business.');
  if (!GSTIN.test(gstin)) {
    return w('A GSTIN has 15 characters: 2 digits, the PAN of the business, a digit or a letter, Z, and one more. The GST certificate shows it.');
  }
  if (checkCharacter(gstin.slice(0, 14)) !== gstin[14]) {
    return w('This GSTIN has a typing mistake: its last character does not fit the others. Please type it again from the GST certificate.');
  }
  const pan = big(panTyped);
  if (!panSaid(pan) && gstin.slice(2, 12) !== pan) {
    return w('A GSTIN holds the PAN of the business, from its 3rd to its 12th character. This one holds another PAN.');
  }
  const at = states.find((s) => s.name === state);
  if (at && at.code !== gstin.slice(0, 2)) {
    const of = states.find((s) => s.code === gstin.slice(0, 2));
    return of
      ? fill(w('This GSTIN is of {of}. Please type the GSTIN of the business in {state}, where the courier picks up.'), {
          of: of.name,
          state,
        })
      : fill(w('This GSTIN has no state we know. Please type the GSTIN of the business in {state}, where the courier picks up.'), {
          state,
        });
  }
  return '';
}

export function ifscSaid(typed: string): string {
  const ifsc = big(typed);
  if (!ifsc) return w('Please type the IFSC of the branch.');
  return IFSC.test(ifsc)
    ? ''
    : w('An IFSC has 11 letters and digits, such as SBIN0001234. The cheque book and the passbook show it.');
}

/** The account number, typed twice so that a typing mistake does not send the money to somebody else. */
export function accountSaid(typed: string, again: string): Partial<Record<'account' | 'accountAgain', string>> {
  const number = bare(typed);
  if (!number) return { account: w('Please type the account number.') };
  if (!ACCOUNT.test(number)) return { account: w('An account number has 9 to 18 digits.') };
  return number === bare(again) ? {} : { accountAgain: w('The two account numbers are not the same. Please type it again.') };
}

export function pinSaid(typed: string): string {
  const pin = bare(typed);
  if (!pin) return w('Please type the PIN code.');
  return PIN.test(pin) ? '' : w('A PIN code has 6 digits.');
}

/** A line of the form: there, and not too long. */
function line(typed: string, missing: string, most: number): string {
  const text = typed.trim().replace(/\s+/g, ' ');
  if (!text) return missing;
  return text.length > most ? fill(w('Please keep this under {most} letters.'), { most }) : '';
}

/** Everything wrong with the form, by the names of its boxes; nothing when the server may have it. */
export function wrongs(t: Typed, states: readonly GstState[]): Record<string, string> {
  const said: Record<string, string> = {};
  const put = (name: string, message: string): void => {
    if (message) said[name] = message;
  };
  put('shownName', line(t.shownName, w('Please write the name the shop shows for you.'), 60));
  if (!said['shownName'] && WEB.test(t.shownName)) {
    put('shownName', w('Please leave web and email addresses out of the name: shoppers see it.'));
  }
  if (!said['shownName'] && PHONE.test(t.shownName)) {
    put('shownName', w('Please leave phone numbers out of the name: shoppers see it.'));
  }
  put('businessName', line(t.businessName, w('Please write the name of the business, as the GST certificate has it.'), 100));
  put('contactName', line(t.contactName, w('Please write the name of who we talk to.'), 80));
  put('pan', panSaid(t.pan));
  put('state', states.some((s) => s.name === t.state) ? '' : w('Please choose the state.'));
  put('gstin', gstinSaid(t.gstin, t.pan, t.state, states));
  put('address', line(t.address, w('Please write the address the courier picks up from.'), 200));
  put('town', line(t.town, w('Please write the town or city.'), 60));
  put('pin', pinSaid(t.pin));
  put('holder', line(t.holder, w('Please write the name on the bank account.'), 100));
  Object.assign(said, accountSaid(t.account, t.accountAgain));
  put('ifsc', ifscSaid(t.ifsc));
  return said;
}
