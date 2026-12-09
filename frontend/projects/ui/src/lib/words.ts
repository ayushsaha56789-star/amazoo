import { NgTemplateOutlet } from '@angular/common';
import {
  Component,
  computed,
  contentChildren,
  input,
  Service,
  signal,
  TemplateRef,
} from '@angular/core';

/** The languages a shop speaks: English, and Hindi. */
export type Language = 'en' | 'hi';

/** The words of another language, each found by its English. */
export type Dictionary = Readonly<Record<string, string>>;

/** What goes into the {name} places of a sentence. */
export type Fill = Readonly<Record<string, string | number | null | undefined>>;

const PLACE = /\{(\w+)\}/g;

/**
 * Puts the values into the {name} places of a sentence. A place that is not among the values stays as it is, such as
 * the {0} of a part of a <ui-t>; a value that is not there yet is nothing, as in a template.
 */
export function fill(text: string, values?: Fill): string {
  return values
    ? text.replace(PLACE, (place, name: string) =>
        name in values ? String(values[name] ?? '') : place,
      )
    : text;
}

/** The days and months of the calendar, as Hindi writes them. */
const DAYS: Readonly<Record<string, string>> = {
  Monday: 'सोमवार',
  Tuesday: 'मंगलवार',
  Wednesday: 'बुधवार',
  Thursday: 'गुरुवार',
  Friday: 'शुक्रवार',
  Saturday: 'शनिवार',
  Sunday: 'रविवार',
};
const MONTHS: Readonly<Record<string, string>> = {
  January: 'जनवरी',
  February: 'फ़रवरी',
  March: 'मार्च',
  April: 'अप्रैल',
  May: 'मई',
  June: 'जून',
  July: 'जुलाई',
  August: 'अगस्त',
  September: 'सितंबर',
  October: 'अक्तूबर',
  November: 'नवंबर',
  December: 'दिसंबर',
};
/** A day only before a date, as in "Thursday, 10 December": "Sunday" alone may be a word of a product's name. */
const DAY = new RegExp(`\\b(${Object.keys(DAYS).join('|')})(?=,? \\d)`, 'g');
/** A month only next to a number, as in a date: "May" alone may be a word of a sentence. */
const MONTH = new RegExp(
  `(?<=\\d,? )(${Object.keys(MONTHS).join('|')})\\b|\\b(${Object.keys(MONTHS).join('|')})(?=,? \\d)`,
  'g',
);

/** A number, such as the 25 of "25 seconds", or the 1,299 of "₹1,299". */
const NUMBER = /^[\d.,:]+$/;

/** A sentence with {name} places, which finds the same sentence with the values in them. */
interface Pattern {
  readonly match: RegExp;
  readonly names: readonly string[];
  readonly words: string;
}

function patternOf(key: string, words: string): Pattern | null {
  // a sentence of places only, such as "{0}", would take any text
  if (!/\p{L}/u.test(key.replace(PLACE, ''))) return null;
  const names: string[] = [];
  let source = '';
  let at = 0;
  for (const place of key.matchAll(PLACE)) {
    source += escape(key.slice(at, place.index)) + '(.+?)';
    names.push(place[1]);
    at = place.index + place[0].length;
  }
  if (!names.length) return null;
  return { match: new RegExp(`^${source}${escape(key.slice(at))}$`, 's'), names, words };
}

function escape(text: string): string {
  return text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

/**
 * The words the shop says, in the language it speaks to this person. Every sentence is found by its English, so a
 * sentence without words of its own yet stays English, and never shows as a key or a blank. A person's language comes
 * with the first page and stays: choosing another one loads the page again.
 */
@Service()
export class Words<K extends string = string> {
  private readonly spoken = signal<Language>('en');
  /** The language the shop speaks to this person. */
  readonly language = this.spoken.asReadonly();

  private dictionary: Dictionary = {};
  /** The sentences with places, the longest words first, so that the closest one wins. */
  private patterns: readonly Pattern[] = [];

  /** Speaks a language, with its words. */
  use(language: Language, dictionary: Dictionary = {}): void {
    this.dictionary = language === 'en' ? {} : dictionary;
    this.patterns = Object.entries(this.dictionary)
      .map(([key, words]) => (words ? patternOf(key, words) : null))
      .filter((pattern): pattern is Pattern => pattern !== null)
      .sort(
        (a, b) =>
          b.match.source.replace(/\(\.\+\?\)/g, '').length -
          a.match.source.replace(/\(\.\+\?\)/g, '').length,
      );
    this.spoken.set(language);
  }

  /**
   * A sentence of the shop, with the values in its places: in the language spoken, or English while it has no words.
   * Its values speak that language too where the shop knows them, such as a date, or a sentence of its own.
   */
  t(key: K, values?: Fill): string {
    const words = this.dictionary[key];
    if (!words || !values) return fill(words || key, values);
    const spoken: Record<string, string | number | null | undefined> = {};
    for (const [name, value] of Object.entries(values))
      spoken[name] = typeof value === 'string' ? this.part(value) : value;
    return fill(words, spoken);
  }

  /**
   * Any sentence, such as one the shop's server wrote, or one put together in code: its words when it is one the shop
   * knows, also with other values in its places; else the days and months of a date in it; else as it came.
   */
  tx(text: string): string {
    if (this.spoken() === 'en' || !text) return text;
    const whole = this.known(text);
    if (whole !== null) return whole;
    // a list of parts the shop knows, such as the rules of a coupon: "10% off, up to ₹200, until 31 December"
    const parts = text.split(', ');
    if (parts.length > 1) {
      const known = parts.map((part) => this.known(part));
      if (known.every((part) => part !== null)) return known.join(', ');
    }
    return this.calendar(text);
  }

  /** Each sentence of a record, such as those a server wrote at the fields of a form, as {@link tx} says it. */
  txEach(texts: Readonly<Record<string, string>>): Record<string, string> {
    return Object.fromEntries(Object.entries(texts).map(([name, text]) => [name, this.tx(text)]));
  }

  /** The words of a sentence the shop knows, also with other values in its places; else null. */
  private known(text: string): string | null {
    const known = this.dictionary[text];
    if (known) return known;
    for (const pattern of this.patterns) {
      const found = pattern.match.exec(text);
      if (found) {
        const values: Record<string, string> = {};
        pattern.names.forEach((name, i) => (values[name] = this.part(found[i + 1])));
        return fill(pattern.words, values);
      }
    }
    return null;
  }

  /**
   * A value in the place of a sentence: a word the shop knows, a number with its word, a date, or as it is, such as a
   * name or a price.
   */
  private part(text: string): string {
    return this.dictionary[text] || this.counted(text) || this.calendar(text);
  }

  /**
   * A number with its word, such as the "25 seconds" a server puts into a sentence: the words of a sentence the shop
   * knows with only numbers in its places. A name is never one, as it would be with words in the places.
   */
  private counted(text: string): string | null {
    if (!/\d/.test(text)) return null;
    for (const pattern of this.patterns) {
      const found = pattern.match.exec(text);
      if (found && found.slice(1).every((value) => NUMBER.test(value))) {
        return fill(
          pattern.words,
          Object.fromEntries(pattern.names.map((name, i) => [name, found[i + 1]])),
        );
      }
    }
    return null;
  }

  private calendar(text: string): string {
    return text.replace(DAY, (day) => DAYS[day]).replace(MONTH, (month) => MONTHS[month]);
  }
}

/**
 * A sentence with parts of its own, such as a link or bold words, in the order its language puts them. Its text has
 * {0}, {1} … where the parts go, and the parts are the <ng-template>s inside it, in the order of the English:
 *
 *   <ui-t [text]="'Open it in {0} and press Cancel.' | t"><ng-template><a routerLink="/orders">…</a></ng-template></ui-t>
 */
@Component({
  selector: 'ui-t',
  imports: [NgTemplateOutlet],
  // The words are in an <ng-container> of their own, so that no space of this template comes before or after them.
  template: `@for (piece of pieces(); track $index) {
    @if (piece.part === null) {
      <ng-container>{{ piece.text }}</ng-container>
    } @else {
      <ng-container [ngTemplateOutlet]="parts()[piece.part] ?? null" />
    }
  }`,
  styles: `
    :host {
      display: contents;
    }
  `,
})
export class Sentence {
  /** The sentence, already in its language, with {0}, {1} … for its parts. */
  readonly text = input.required<string>();

  protected readonly parts = contentChildren(TemplateRef);

  protected readonly pieces = computed(() => {
    const text = this.text();
    const pieces: { text: string; part: number | null }[] = [];
    let at = 0;
    for (const place of text.matchAll(/\{(\d+)\}/g)) {
      if (place.index > at) pieces.push({ text: text.slice(at, place.index), part: null });
      pieces.push({ text: '', part: Number(place[1]) });
      at = place.index + place[0].length;
    }
    if (at < text.length) pieces.push({ text: text.slice(at), part: null });
    return pieces;
  });
}
