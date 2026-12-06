import type { DeliveryAreaRow } from 'ui';

import { Refused } from '../core/server';
import { areaOf, DAYS, days, PLACE, PREFIX, readDays, readPin, readPlace, readPrefix, verdict } from './words';

const AREAS: DeliveryAreaRow[] = [
  { prefix: '5', place: 'South India', extraDays: 3 },
  { prefix: '56', place: 'Karnataka', extraDays: 1 },
  { prefix: '560', place: 'Bengaluru', extraDays: 0 },
  { prefix: '6', place: 'South India', extraDays: 3 },
];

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

describe('where the shop delivers', () => {
  it('finds the area of a PIN code by the longest start that fits', () => {
    expect(areaOf('560001', AREAS)?.place).toBe('Bengaluru');
    expect(areaOf('562101', AREAS)?.place).toBe('Karnataka');
    expect(areaOf('500001', AREAS)?.place).toBe('South India');
    expect(areaOf('411001', AREAS)).toBeNull();
    expect(areaOf('560001', [])).toBeNull();
  });

  it('says what a PIN code gets', () => {
    expect(verdict('560001', AREAS)).toBe('We deliver to 560001: it is in Bengaluru, with no extra days.');
    expect(verdict('562101', AREAS)).toBe('We deliver to 562101: it is in Karnataka, with 1 extra working day.');
    expect(verdict('600001', AREAS)).toBe('We deliver to 600001: it is in South India, with 3 extra working days.');
    expect(verdict('411001', AREAS)).toBe('We do not deliver to 411001 yet.');
    expect(days(30)).toBe('30 extra working days');
  });

  it('reads the first digits as the server does, and finds the mistakes before asking it', () => {
    expect(readPrefix(' 799 101 ', AREAS)).toBe('799101');
    expect(readPrefix('4', AREAS)).toBe('4');
    for (const wrong of ['', '0799', '1234567', '56o', '56-0']) {
      expect(said(() => readPrefix(wrong, AREAS), 'prefix'), wrong).toBe(PREFIX);
    }
    expect(said(() => readPrefix('90', AREAS), 'prefix')).toBe(
      'PIN codes that start with 9 are of the Army Postal Service, which couriers do not reach.',
    );
    expect(said(() => readPrefix('5 60', AREAS), 'prefix')).toBe(
      'PIN codes that start with 560 are in the list already, as Bengaluru: change that one.',
    );
  });

  it('reads a PIN code to try, the place and the days', () => {
    expect(readPin(' 560 001 ')).toBe('560001');
    for (const wrong of ['', '56000', '5600011', '060001', 'abcdef']) {
      expect(said(() => readPin(wrong), 'pin'), wrong).toBe('A PIN code has 6 digits.');
    }
    expect(readPlace('  Zq   town ')).toBe('Zq town');
    expect(said(() => readPlace('   '), 'place')).toBe(PLACE);
    expect(said(() => readPlace('x'.repeat(41)), 'place')).toBe('A place has at most 40 letters.');
    expect(readPlace('x'.repeat(40))).toHaveLength(40);
    expect(readDays('')).toBe(0);
    expect(readDays(' 4 ')).toBe(4);
    expect(readDays('30')).toBe(30);
    for (const wrong of ['31', '-1', '2.5', 'two', '100']) {
      expect(said(() => readDays(wrong), 'extraDays'), wrong).toBe(DAYS);
    }
  });
});
