import type { OrderLine } from 'ui';

import { paise } from '../cart/money';

/**
 * What "count" of the things of a line cost, in paise, less their share of what a coupon took off the line: all of it
 * for all of them, else their part of it, rounded up to the paisa, as the shop works it out.
 */
export function paid(line: OrderLine, count: number): number {
  if (!count) return 0;
  const off = line.off ? paise(line.off) : 0;
  const share = count === line.quantity ? off : Math.ceil((off * count) / line.quantity);
  return paise(line.each) * count - share;
}
