import { inject, Pipe, type PipeTransform } from '@angular/core';
import { type Fill, Words } from 'ui';

import type { HI } from './hi';

/** A sentence of the shop: its English, which also finds its Hindi. */
export type Key = keyof typeof HI;

/** The words of the shop, which know its sentences: a sentence without Hindi does not build. */
export function injectWords(): Words<Key> {
  return inject(Words);
}

/** A sentence of the shop in the language it speaks: {{ 'Your orders' | t }}, {{ 'Hello {name}' | t: { name } }}. */
@Pipe({ name: 't' })
export class T implements PipeTransform {
  private readonly words = injectWords();

  transform(key: Key, values?: Fill): string {
    return this.words.t(key, values);
  }
}

/** A sentence from elsewhere, such as the shop's server, or a day: its Hindi when the shop knows it, else as it is. */
@Pipe({ name: 'tx' })
export class Tx implements PipeTransform {
  private readonly words = inject(Words);

  transform(text: string | null | undefined): string {
    return text ? this.words.tx(text) : '';
  }
}

/** A sentence of the shop kept for later, as in a list of reasons: shown in its language with | tx or words.tx. */
export function w<K extends Key>(key: K): K {
  return key;
}
