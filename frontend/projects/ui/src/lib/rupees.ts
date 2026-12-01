import { Pipe, type PipeTransform } from '@angular/core';

/** "1299.00" becomes "₹1,299" and "49.50" becomes "₹49.50". Works on the text itself, so nothing is ever rounded. */
export function rupees(amount: string): string {
  const [whole, rest = ''] = amount.split('.');
  const last = whole.slice(-3);
  const before = whole.slice(0, -3).replace(/\B(?=(\d{2})+(?!\d))/g, ',');
  const paise = isZero(rest) ? '' : `.${rest.padEnd(2, '0')}`;
  return `₹${before ? `${before},` : ''}${last}${paise}`;
}

/** Nothing to pay. For "Free" in place of "₹0". */
export function isZero(amount: string): boolean {
  return !/[1-9]/.test(amount);
}

@Pipe({ name: 'rupees' })
export class Rupees implements PipeTransform {
  readonly transform = rupees;
}
