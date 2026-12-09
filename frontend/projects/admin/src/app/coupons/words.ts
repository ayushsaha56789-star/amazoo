import { mistake } from '../catalogue/words';

/** What the server says too, so that a mistake reads the same wherever it is found. */
export const CODE = 'A code has 4 to 20 capital letters and digits, such as DIWALI10.';
export const PERCENT = 'A percent off is a whole number from 1 to 50.';
export const MORE_THAN_0 = 'The amount must be more than 0.';
export const AT_MOST = 'The amount can be at most ₹10,00,000.';
export const WHOLE = 'Whole rupees, without paise, such as 100.';
export const USES = 'The number of orders is a whole number from 1 to 10,00,000.';
const AMOUNT = 'Write an amount in rupees, such as 100.';
const MOST = 1_000_000;

/** The code as the server keeps it: spaces left out, in capitals. Throws the mistake at the field. */
export function readCode(typed: string): string {
  const code = typed.replace(/\s+/g, '').toUpperCase();
  if (!/^[A-Z0-9]{4,20}$/.test(code)) throw mistake('code', CODE);
  return code;
}

/** A percent off, with or without "%". */
export function readPercent(typed: string): number {
  const plain = typed.replace(/[%\s]/g, '');
  if (!plain) throw mistake('percent', 'Write the percent it takes off.');
  const percent = Number(plain);
  if (!/^\d{1,2}$/.test(plain) || percent < 1 || percent > 50) throw mistake('percent', PERCENT);
  return percent;
}

/**
 * Whole rupees as people type them, such as "1,299", "₹ 500" or "100.00", for the field "field": nothing when nothing
 * is typed and it may be empty. "zero" lets 0 be one. Paise are refused, as what a coupon takes off is whole rupees.
 */
export function readOff(field: string, typed: string, needed: boolean, zero = false): number | undefined {
  const plain = typed.replace(/[₹,\s]/g, '').replace(/^rs\.?/i, '');
  if (!plain) {
    if (needed) throw mistake(field, 'Write the amount it takes off.');
    return undefined;
  }
  const parts = /^(\d+)(?:\.(\d+))?$/.exec(plain);
  if (!parts) throw mistake(field, AMOUNT);
  if (/[1-9]/.test(parts[2] ?? '')) throw mistake(field, WHOLE);
  const amount = Number(plain);
  if (amount > MOST) throw mistake(field, AT_MOST);
  if (amount === 0 && !zero) throw mistake(field, MORE_THAN_0);
  return amount;
}

/** How many orders may use it: nothing for no limit. */
export function readUses(typed: string): number | undefined {
  const plain = typed.replace(/[,\s]/g, '');
  if (!plain) return undefined;
  const uses = Number(plain);
  if (!/^\d{1,7}$/.test(plain) || uses < 1 || uses > MOST) throw mistake('uses', USES);
  return uses;
}
