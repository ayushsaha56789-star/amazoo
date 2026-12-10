import { Refused } from '../core/server';

export const RATE = 'Please write a percent from 0 to 99.99, with at most 2 digits after the point.';
export const REFERENCE = "Please write the bank's number for the payment (UTR): 6 to 35 letters and digits.";

/**
 * A rate as people type it, with or without "%": 0 is a rate too, and an empty field is none. Throws the mistake at
 * the field.
 */
export function readRate(typed: string, field: string): number | undefined {
  const plain = typed.replace(/[%\s]/g, '');
  if (!plain) return undefined;
  if (!/^\d{1,2}(\.\d{1,2})?$/.test(plain)) throw new Refused(422, RATE, { [field]: RATE });
  return Number(plain);
}

/** The bank's number for a payment, as the bank writes it: capitals and digits, the spaces taken out. */
export function readReference(typed: string): string {
  const plain = typed.replace(/\s/g, '').toUpperCase();
  if (!/^[A-Z0-9]{6,35}$/.test(plain)) throw new Refused(422, REFERENCE, { reference: REFERENCE });
  return plain;
}

/** "7.5%", or "not written yet". */
export function rate(percent: number | null | undefined): string {
  return percent === undefined || percent === null ? 'not written yet' : `${percent}%`;
}

/** "Red, size M", or nothing when the product comes in one kind only. */
export function kind(colour: string, size: string): string {
  return [colour, size ? `size ${size}` : ''].filter(Boolean).join(', ');
}
