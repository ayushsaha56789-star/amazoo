import type { OrderLine } from 'ui';

import { paid } from './money-back';

/** 3 things of ₹100 each, and the coupon took ₹10 off the line. */
const line = (off?: string): OrderLine => ({
  slug: 'x',
  name: 'Chai mug',
  colour: 'White',
  size: '',
  quantity: 3,
  each: '100.00',
  sum: '300.00',
  returnDays: 7,
  back: 'ANY',
  ...(off === undefined ? {} : { off }),
});

describe('what comes back for things sent back', () => {
  it('is the price of each without a coupon', () => {
    expect(paid(line(), 0)).toBe(0);
    expect(paid(line(), 1)).toBe(10000);
    expect(paid(line(), 3)).toBe(30000);
  });

  it('is what was paid with a coupon: all of it for all, a share rounded up to the paisa for some', () => {
    expect(paid(line('10.00'), 3)).toBe(29000);
    // as the shop works it out: ₹10 × 1 / 3 is ₹3.34 off, ₹10 × 2 / 3 is ₹6.67 off
    expect(paid(line('10.00'), 1)).toBe(9666);
    expect(paid(line('10.00'), 2)).toBe(19333);
    expect(paid(line('10.00'), 0)).toBe(0);
  });

  it('never gives back more than was paid, also when the things come back one by one', () => {
    expect(paid(line('10.00'), 1) + paid(line('10.00'), 2)).toBeLessThanOrEqual(paid(line('10.00'), 3));
    expect(paid(line('10.00'), 1) * 3).toBeLessThanOrEqual(paid(line('10.00'), 3));
  });
});
