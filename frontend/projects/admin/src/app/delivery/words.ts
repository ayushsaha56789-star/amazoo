import type { DeliveryAreaRow } from 'ui';

import { mistake } from '../catalogue/words';

/** What the server says too, so that a mistake reads the same wherever it is found. */
export const PREFIX = 'Write the first 1 to 6 digits of the PIN codes, such as 560 for Bengaluru.';
export const PLACE = 'Please write the place, such as Bengaluru.';
export const DAYS = 'The extra days are a whole number from 0 to 30.';
const ARMY = 'PIN codes that start with 9 are of the Army Postal Service, which couriers do not reach.';
const LONGEST_PLACE = 40;

/** "no extra days", "1 extra working day", "3 extra working days". */
export const days = (extra: number): string =>
  extra === 0 ? 'no extra days' : `${extra} extra working day${extra === 1 ? '' : 's'}`;

/** The area a PIN code is in, as the server finds it: the longest start that fits counts. */
export function areaOf(pin: string, areas: readonly DeliveryAreaRow[]): DeliveryAreaRow | null {
  let found: DeliveryAreaRow | null = null;
  for (const area of areas) {
    if (pin.startsWith(area.prefix) && area.prefix.length > (found?.prefix.length ?? 0)) found = area;
  }
  return found;
}

/** What "Try a PIN code" says about one. */
export function verdict(pin: string, areas: readonly DeliveryAreaRow[]): string {
  const area = areaOf(pin, areas);
  return area
    ? `We deliver to ${pin}: it is in ${area.place}, with ${days(area.extraDays)}.`
    : `We do not deliver to ${pin} yet.`;
}

/** The first digits of PIN codes as an owner typed them, spaces left out. Throws the mistake at the field. */
export function readPrefix(typed: string, areas: readonly DeliveryAreaRow[]): string {
  const digits = typed.replace(/\s+/g, '');
  if (!/^[1-9]\d{0,5}$/.test(digits)) throw mistake('prefix', PREFIX);
  if (digits.startsWith('9')) throw mistake('prefix', ARMY);
  const there = areas.find((a) => a.prefix === digits);
  if (there) {
    throw mistake('prefix', `PIN codes that start with ${digits} are in the list already, as ${there.place}: change that one.`);
  }
  return digits;
}

/** A PIN code to try: 6 digits that do not start with 0. */
export function readPin(typed: string): string {
  const digits = typed.replace(/\s+/g, '');
  if (!/^[1-9]\d{5}$/.test(digits)) throw mistake('pin', 'A PIN code has 6 digits.');
  return digits;
}

/** The place as people read it. The server tidies it the same way. */
export function readPlace(typed: string): string {
  const plain = typed.replace(/\s+/g, ' ').trim();
  if (!plain) throw mistake('place', PLACE);
  if (plain.length > LONGEST_PLACE) throw mistake('place', `A place has at most ${LONGEST_PLACE} letters.`);
  return plain;
}

/** The extra days as typed: nothing is 0. */
export function readDays(typed: string): number {
  const plain = typed.replace(/\s+/g, '');
  if (!plain) return 0;
  if (!/^\d{1,2}$/.test(plain) || Number(plain) > 30) throw mistake('extraDays', DAYS);
  return Number(plain);
}
