import { Refused } from '../core/server';
import { RATE, readRate, readReference, REFERENCE } from './words';

function said(check: () => unknown, field: string): string {
  try {
    check();
  } catch (e) {
    expect(e).toBeInstanceOf(Refused);
    return (e as Refused).fields[field] ?? '';
  }
  throw new Error('nothing was wrong');
}

describe('the rates of the payouts as the owner types them', () => {
  it('reads a percent with or without "%", 0 too, and nothing when empty', () => {
    expect(readRate('1', 'tcs')).toBe(1);
    expect(readRate(' 0.1 % ', 'tds')).toBe(0.1);
    expect(readRate('0', 'tds')).toBe(0);
    expect(readRate('99.99', 'commissionGst')).toBe(99.99);
    expect(readRate('', 'tcs')).toBeUndefined();
  });

  it('says what is wrong at the field', () => {
    expect(said(() => readRate('100', 'tcs'), 'tcs')).toBe(RATE);
    expect(said(() => readRate('1.234', 'tds'), 'tds')).toBe(RATE);
    expect(said(() => readRate('-1', 'percent'), 'percent')).toBe(RATE);
    expect(said(() => readRate('one', 'tcs'), 'tcs')).toBe(RATE);
  });
});

describe('the bank’s number for a payment', () => {
  it('takes capitals and digits, the spaces out', () => {
    expect(readReference(' utr 0000 test01 ')).toBe('UTR0000TEST01');
  });

  it('refuses what is too short or has other signs', () => {
    expect(said(() => readReference('12'), 'reference')).toBe(REFERENCE);
    expect(said(() => readReference('UTR-0000-01'), 'reference')).toBe(REFERENCE);
  });
});
