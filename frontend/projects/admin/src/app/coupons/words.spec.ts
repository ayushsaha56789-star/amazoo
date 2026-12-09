import { Refused } from '../core/server';
import { AT_MOST, CODE, MORE_THAN_0, PERCENT, readCode, readOff, readPercent, readUses, USES, WHOLE } from './words';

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

describe('making a coupon', () => {
  it('reads a code without spaces, in capitals', () => {
    expect(readCode(' diwali 10 ')).toBe('DIWALI10');
    expect(readCode('ABCD')).toBe('ABCD');
    expect(said(() => readCode('ABC'), 'code')).toBe(CODE);
    expect(said(() => readCode('A'.repeat(21)), 'code')).toBe(CODE);
    expect(said(() => readCode('DIWALI-10'), 'code')).toBe(CODE);
  });

  it('reads a percent from 1 to 50, with or without the sign', () => {
    expect(readPercent('10')).toBe(10);
    expect(readPercent('50 %')).toBe(50);
    expect(said(() => readPercent('0'), 'percent')).toBe(PERCENT);
    expect(said(() => readPercent('51'), 'percent')).toBe(PERCENT);
    expect(said(() => readPercent('12.5'), 'percent')).toBe(PERCENT);
    expect(said(() => readPercent(''), 'percent')).toBe('Write the percent it takes off.');
  });

  it('reads whole rupees as people type them', () => {
    expect(readOff('flat', '₹ 1,299', true)).toBe(1299);
    expect(readOff('flat', 'Rs. 50', true)).toBe(50);
    expect(readOff('flat', '100.00', true)).toBe(100);
    expect(readOff('most', '', false)).toBeUndefined();
    expect(readOff('minItems', '0', false, true)).toBe(0);
    expect(said(() => readOff('flat', '', true), 'flat')).toBe('Write the amount it takes off.');
    expect(said(() => readOff('flat', '0', true), 'flat')).toBe(MORE_THAN_0);
    expect(said(() => readOff('flat', '49.50', true), 'flat')).toBe(WHOLE);
    expect(said(() => readOff('minItems', '998.5', false, true), 'minItems')).toBe(WHOLE);
    expect(said(() => readOff('flat', '10.505', true), 'flat')).toBe(WHOLE);
    expect(said(() => readOff('most', '1000001', false), 'most')).toBe(AT_MOST);
    expect(said(() => readOff('most', 'ten', false), 'most')).toBe('Write an amount in rupees, such as 100.');
  });

  it('reads how many orders may use it, or no limit', () => {
    expect(readUses('')).toBeUndefined();
    expect(readUses('1,000')).toBe(1000);
    expect(said(() => readUses('0'), 'uses')).toBe(USES);
    expect(said(() => readUses('10000001'), 'uses')).toBe(USES);
    expect(said(() => readUses('2.5'), 'uses')).toBe(USES);
  });
});
