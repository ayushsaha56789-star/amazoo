import { rupees } from 'ui';

import { Refused } from '../core/server';

/** The three states of a product, as the pages say them. */
export const STATE_NAMES: Readonly<Record<string, string>> = {
  draft: 'Draft',
  live: 'On sale',
  stopped: 'Off sale',
};

export const stateName = (state: string): string => STATE_NAMES[state] ?? state;

/** 1299 becomes "₹1,299" and 49.5 becomes "₹49.50". */
export const money = (amount: number): string => rupees(amount.toFixed(2));

/**
 * Rupees as people type them, such as "1,299" or "₹ 49.50". Null when nothing is typed, NaN when it is not an amount
 * of rupees with at most two digits of paise.
 */
export function readRupees(text: string): number | null {
  const plain = text.replace(/[₹,\s]/g, '').replace(/^rs\.?/i, '');
  if (!plain) return null;
  return /^\d{1,7}(\.\d{1,2})?$/.test(plain) ? Number(plain) : Number.NaN;
}

/** "1 product", "2 products", "1,250 products". */
export const count = (n: number, one: string, many = `${one}s`): string =>
  `${n.toLocaleString('en-IN')} ${n === 1 ? one : many}`;

/** "a, b and c". */
export function listed(parts: readonly string[]): string {
  return parts.length < 2 ? (parts[0] ?? '') : `${parts.slice(0, -1).join(', ')} and ${parts.at(-1)}`;
}

/** A mistake found before asking the server, shown at its field like the ones the server finds. */
export const mistake = (field: string, text: string): Refused => new Refused(422, text, { [field]: text });

/**
 * The server names the fields of lists like "facts[2]" or "tags[0].value". A form may show them at one field: this
 * moves each to the field that "where" names, with "Line 3: " and the like before it when "where" says so.
 */
export function moved(e: unknown, where: (field: string) => { field: string; prefix?: string } | null): unknown {
  if (!(e instanceof Refused)) return e;
  const fields: Record<string, string> = {};
  for (const [field, text] of Object.entries(e.fields)) {
    const to = where(field);
    const name = to?.field ?? field;
    if (!fields[name]) fields[name] = `${to?.prefix ?? ''}${text}`;
  }
  return new Refused(e.status, e.message, fields);
}
