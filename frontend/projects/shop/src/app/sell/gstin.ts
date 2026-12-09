/** The characters of a GSTIN, each counting as its place here. */
const CHARACTERS = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ';

/**
 * The 15th character of a GSTIN, from the 14 before it: each counts as its place in 0-9 and A-Z, every second one
 * twice, and what the sums of their two base-36 digits add up to says the character that makes it a whole 36.
 */
export function checkCharacter(first14: string): string {
  let sum = 0;
  for (let i = 0; i < 14; i++) {
    const product = CHARACTERS.indexOf(first14[i]) * (i % 2 === 0 ? 1 : 2);
    sum += Math.floor(product / 36) + (product % 36);
  }
  return CHARACTERS[(36 - (sum % 36)) % 36];
}
