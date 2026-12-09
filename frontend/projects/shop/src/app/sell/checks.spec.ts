import { Words } from 'ui';

import { HI } from '../words/hi';
import { accountSaid, checkCharacter, gstinSaid, ifscSaid, panSaid, pinSaid, type Typed, wrongs } from './checks';

const STATES = [
  { name: 'Karnataka', code: '29' },
  { name: 'Kerala', code: '32' },
];

/** A GSTIN made up for a test: the state's code, the PAN, 1, Z and the character that fits. */
const made = (code: string, pan: string): string => `${code}${pan}1Z${checkCharacter(`${code}${pan}1Z`)}`;

const PAN = 'ABCFK1234Q';
const FORM: Typed = {
  shownName: 'Rao Kitchen',
  businessName: 'Rao Kitchen Traders',
  contactName: 'Asha Rao',
  pan: PAN,
  gstin: made('29', PAN),
  address: 'Shop 4, 2nd Main Road, Jayanagar',
  town: 'Bengaluru',
  state: 'Karnataka',
  pin: '560011',
  holder: 'Rao Kitchen Traders',
  account: '1234 5678 9',
  accountAgain: '123456789',
  ifsc: 'abcd0123456',
};

describe('the checks of selling on the shop', () => {
  it('finds the check character of the GST portal', () => {
    // the sample GSTIN that the GST portal publishes
    expect(checkCharacter('27AAPFU0939F1Z')).toBe('V');
  });

  it('takes a PAN whose 4th letter says who holds it', () => {
    expect(panSaid(' abcpk 1234q ')).toBe('');
    expect(panSaid('')).toBe('Please type the PAN of the business.');
    expect(panSaid('ABCPK1234')).toMatch(/^A PAN has 10 characters/);
    expect(panSaid('ABCXK1234Q')).toMatch(/4th letter/);
  });

  it('takes a GSTIN of the PAN, in the state of the pick-up, without a typing mistake', () => {
    const gstin = made('29', PAN);
    expect(gstinSaid(gstin.toLowerCase(), PAN, 'Karnataka', STATES)).toBe('');
    expect(gstinSaid('', PAN, 'Karnataka', STATES)).toBe('Please type the GSTIN of the business.');
    expect(gstinSaid(gstin.slice(0, 14), PAN, 'Karnataka', STATES)).toMatch(/^A GSTIN has 15 characters/);
    const wrongEnd = gstin.slice(0, 14) + (gstin[14] === '0' ? '1' : '0');
    expect(gstinSaid(wrongEnd, PAN, 'Karnataka', STATES)).toMatch(/typing mistake/);
    // one character typed wrong anywhere is found
    const swapped = gstin.slice(0, 5) + (gstin[5] === 'A' ? 'B' : 'A') + gstin.slice(6);
    expect(gstinSaid(swapped, PAN, 'Karnataka', STATES)).toMatch(/typing mistake/);
    expect(gstinSaid(gstin, 'ABCFK1234R', 'Karnataka', STATES)).toMatch(/another PAN/);
    expect(gstinSaid(gstin, 'not a pan', 'Karnataka', STATES)).toBe('');
    expect(gstinSaid(gstin, PAN, 'Kerala', STATES)).toBe(
      'This GSTIN is of Karnataka. Please type the GSTIN of the business in Kerala, where the courier picks up.',
    );
    expect(gstinSaid(made('99', PAN), PAN, 'Kerala', STATES)).toMatch(/^This GSTIN has no state we know/);
  });

  it('takes an IFSC, an account number typed twice and a PIN code', () => {
    expect(ifscSaid('abcd0 12345x')).toBe('');
    expect(ifscSaid('ABCD112345X')).toMatch(/^An IFSC has 11/);
    expect(accountSaid('1234 5678 9', '123456789')).toEqual({});
    expect(accountSaid('', '')).toEqual({ account: 'Please type the account number.' });
    expect(accountSaid('12345678', '12345678')).toEqual({ account: 'An account number has 9 to 18 digits.' });
    expect(accountSaid('1234567890123456789', '')).toEqual({ account: 'An account number has 9 to 18 digits.' });
    expect(accountSaid('123456789', '123456780')).toEqual({
      accountAgain: 'The two account numbers are not the same. Please type it again.',
    });
    expect(pinSaid('560 011')).toBe('');
    expect(pinSaid('056001')).toBe('A PIN code has 6 digits.');
  });

  it('says everything wrong with the form at once, and nothing for a right one', () => {
    expect(wrongs(FORM, STATES)).toEqual({});
    expect(wrongs({ ...FORM, shownName: 'Pots at www.pots.example', pin: '5600', state: '' }, STATES)).toEqual({
      shownName: 'Please leave web and email addresses out of the name: shoppers see it.',
      state: 'Please choose the state.',
      pin: 'A PIN code has 6 digits.',
    });
    expect(wrongs({ ...FORM, shownName: 'Pots 98765 43210' }, STATES)['shownName']).toMatch(/phone numbers/);
    expect(wrongs({ ...FORM, contactName: 'x'.repeat(81) }, STATES)['contactName']).toBe(
      'Please keep this under 80 letters.',
    );
  });

  it('is said in Hindi on the page once Hindi is chosen, with the names of the states as they are', () => {
    const words = new Words();
    words.use('hi', HI);
    expect(words.tx(panSaid('ABCF1234'))).toBe(
      HI['A PAN has 10 characters: 5 letters, 4 digits and a letter. The PAN card shows it.'],
    );
    expect(words.tx(gstinSaid(made('32', PAN), PAN, 'Karnataka', STATES))).toBe(
      'यह GSTIN Kerala का है। कृपया बिज़नेस का Karnataka वाला GSTIN टाइप करें, जहाँ से कूरियर सामान लेगा।',
    );
    expect(words.tx(wrongs({ ...FORM, contactName: 'x'.repeat(81) }, STATES)['contactName'])).toBe(
      words.t('Please keep this under {most} letters.', { most: 80 }),
    );
  });
});
