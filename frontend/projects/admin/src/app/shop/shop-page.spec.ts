import { Refused } from '../core/server';
import { PERCENT, readCommission } from './shop-page';

/** The message a check gives at its field. */
function said(check: () => unknown, field: string): string {
  try {
    check();
  } catch (e) {
    expect(e).toBeInstanceOf(Refused);
    return (e as Refused).fields[field] ?? '';
  }
  throw new Error('nothing was wrong');
}

describe('the commission as the owner types it', () => {
  it('reads a percent with or without "%", and nothing when empty', () => {
    expect(readCommission('7.5')).toBe(7.5);
    expect(readCommission(' 12 % ')).toBe(12);
    expect(readCommission('0.25')).toBe(0.25);
    expect(readCommission('99.99')).toBe(99.99);
    expect(readCommission('')).toBeUndefined();
    expect(readCommission('  ')).toBeUndefined();
  });

  it('refuses what is not a percent above 0 and below 100, at the field, as the server says it', () => {
    for (const wrong of ['0', '0.00', '100', '7.555', '-1', 'ten', '1,5', '.5']) {
      expect(said(() => readCommission(wrong), 'percent')).toBe(PERCENT);
    }
  });
});
