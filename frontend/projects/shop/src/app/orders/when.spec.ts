import type { OrderLine } from 'ui';

import { arrives, counted, onDay, placedOn, things, timeOf, today } from './when';

const line = (name: string, quantity: number): OrderLine => ({
  slug: 'x',
  name,
  colour: 'White',
  size: '',
  quantity,
  each: '249.00',
  sum: `${249 * quantity}.00`,
  returnDays: 7,
  back: 'ANY',
});

describe('the days of an order', () => {
  // 3 December 2026, 20:00 in India
  const now = new Date('2026-12-03T14:30:00Z');

  it('says the day in India, wherever the browser is', () => {
    expect(today(now)).toBe('2026-12-03');
    // 00:30 in India on the 4th is still the 3rd in London
    expect(today(new Date('2026-12-03T19:00:00Z'))).toBe('2026-12-04');
    expect(placedOn('2026-12-03T19:00:00Z', now)).toBe('4 December');
  });

  it('writes the year only for another year', () => {
    expect(placedOn('2026-12-03T09:00:00+05:30', now)).toBe('3 December');
    expect(placedOn('2025-12-30T09:00:00+05:30', now)).toBe('30 December 2025');
  });

  it('says "Arrives" until the day, and "Due" after it', () => {
    expect(arrives('2026-12-05', now)).toBe('Arrives');
    expect(arrives('2026-12-03', now)).toBe('Arrives');
    expect(arrives('2026-12-02', now)).toBe('Due');
  });

  it('says a time as it is in India, wherever the browser is', () => {
    expect(timeOf('2026-12-05T11:05:00Z')).toBe('4:35 pm');
    expect(timeOf('2026-12-05T18:30:00Z')).toBe('12:00 am');
  });

  it('names the last day to send things back with its weekday, the same day everywhere', () => {
    expect(onDay('2026-12-10')).toBe('Thursday, 10 December');
    // a day early in the month, and one in the next year
    expect(onDay('2027-01-01')).toBe('Friday, 1 January');
  });
});

describe('the things of an order', () => {
  it('counts two mugs as two', () => {
    expect(counted([line('Chai mug', 2), line('Kurta', 1)])).toBe(3);
  });

  it('names them in a few words', () => {
    expect(things([line('Chai mug', 1)])).toBe('Chai mug');
    expect(things([line('Chai mug', 2)])).toBe('2 × Chai mug');
    expect(things([line('Chai mug', 2), line('Kurta', 1), line('Lamp', 1)])).toBe('Chai mug and 2 more');
    expect(things([])).toBe('');
  });
});
