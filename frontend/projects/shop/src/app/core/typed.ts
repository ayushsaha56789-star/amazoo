import type { ElementRef } from '@angular/core';

const DIGIT = /\p{Nd}/u;

/** The digits of what was typed, as 0 to 9, from any script, as the server reads them: ९८७ is 987. */
export function digits(typed: string): string {
  return [...typed]
    .filter((c) => DIGIT.test(c))
    .map((c) => {
      // the digits of every script come in rows of ten, 0 first
      const at = c.codePointAt(0)!;
      let zero = at;
      while (DIGIT.test(String.fromCodePoint(zero - 1))) zero--;
      return (at - zero) % 10;
    })
    .join('');
}

/** The ten digits of a mobile number, whether +91 or 0 was typed before them or not. */
export const ten = (typed: string): string => digits(typed).slice(-10);

/** Six digits and nothing else but spaces and dashes, or nothing. */
export function sixDigits(typed: string): string {
  const all = digits(typed);
  return all.length === 6 && /^[\s\p{Nd}-]*$/u.test(typed) ? all : '';
}

/** A wait in words: "25 seconds", "4:05" or "2 hours". */
export function inWords(seconds: number): string {
  if (seconds < 60) return seconds === 1 ? '1 second' : `${seconds} seconds`;
  if (seconds < 3600) return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;
  const hours = Math.ceil(seconds / 3600);
  return hours === 1 ? '1 hour' : `${hours} hours`;
}

/** Goes to a box with what is in it chosen, so that typing replaces it. */
export function pick(box?: ElementRef<HTMLElement> | HTMLElement | null): void {
  const element = box && 'nativeElement' in box ? box.nativeElement : box;
  element?.focus();
  if (element?.tagName === 'INPUT') (element as HTMLInputElement).select();
}
