import { Component, computed, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { type Card, Icon, Photo } from 'ui';

import { address, NOTHING } from '../search/asked';
import { injectWords } from '../words/t';

/** A tile at the top of the front page: a short promise, a few of the things it holds, and a tap to see them all. */
interface Deal {
  look: 'a' | 'b' | 'c' | 'd';
  title: string;
  line: string;
  query: ReturnType<typeof address>;
  cards: Card[];
}

const door = (c: Card) => Number(c.price.door);
const shown = (c: Card) => !!c.picture && !c.soldOut;

/**
 * Four ways in for who has no words yet: small prices, gifts, treats and the fastest things. Each tile is a search the
 * shop already understands ("under 499"), so what it opens is exactly what it says. The things on a tile are the
 * ones on the wall below; a tile with nothing to show is left out.
 */
@Component({
  selector: 'shop-deals',
  host: { '[class.none]': '!deals().length' },
  imports: [RouterLink, Icon, Photo],
  template: `
    @for (d of deals(); track d.look) {
      <a class="deal deal-{{ d.look }}" routerLink="/" [queryParams]="d.query" info="stay">
        <span class="t">{{ d.title }}</span>
        <span class="l">
          @if (d.look === 'd') {
            <ui-icon name="van" />
          }
          {{ d.line }}
        </span>
        <span class="go" aria-hidden="true"><ui-icon name="back" /></span>
        <span class="st" aria-hidden="true">
          @for (c of d.cards; track c.slug) {
            <ui-photo [picture]="c.picture!" [quiet]="true" sizes="80px" />
          }
        </span>
      </a>
    }
  `,
  styles: `
    /* on a wide screen four in a row; narrower, a row that slides */
    :host {
      display: flex;
      gap: 12px;
      overflow-x: auto;
      scroll-snap-type: x mandatory;
      scrollbar-width: none;
      /* room above and below for the soft shadow of the tile pointed at; the margin gives the room back */
      margin: 0 calc(-1 * var(--pr)) -8px calc(-1 * var(--pl));
      padding: 4px var(--pr) 8px var(--pl);
      /* as high as the room kept for the tiles (home.css), also in the moment before they are drawn: nothing below moves */
      min-height: calc(184px + 4px + 8px);
      animation: appear var(--t-page) ease-out both;
    }
    /* the words on top across the whole tile, the things in a row below them; everything fits 184px high */
    .deal {
      flex: 0 0 min(80vw, 300px);
      scroll-snap-align: start;
      scroll-margin-inline: var(--pl);
      position: relative;
      display: grid;
      grid-template-columns: auto minmax(0, 1fr);
      grid-template-rows: auto auto 1fr;
      column-gap: 8px;
      min-height: 184px;
      padding: 16px;
      border-radius: var(--radius-l);
      color: var(--ink);
      text-decoration: none;
      background: var(--x);
      border: 1px solid color-mix(in oklab, var(--ink) 7%, var(--x));
      transition:
        translate var(--t-move) var(--ease),
        border-color var(--t-move) var(--ease),
        box-shadow var(--t-move) var(--ease);
    }
    /* the shop's colours as a breath on each tile, with ink words on all four: violet, pink, lime, and the grey of the
       page's tiles; deeper at night. Named deal-a to deal-d, because the shop already has a .d class for headings (ui
       base.css) */
    .deal-a {
      --x: var(--tint);
    }
    .deal-b {
      --x: light-dark(#ffe8f2, #3a1834);
    }
    .deal-c {
      --x: light-dark(#f1fad0, #232b13);
    }
    .deal-d {
      --x: var(--s3);
    }
    .deal:focus-visible {
      outline: 2px solid var(--acc);
      outline-offset: 2px;
    }
    /* "Here by Wednesday", the longest, stays on one line on the narrowest tile at this size */
    .t {
      grid-column: 1 / -1;
      font-family: var(--display);
      font-size: 20px;
      line-height: 26px;
      font-weight: 600;
    }
    .l {
      grid-column: 1 / -1;
      display: flex;
      align-items: center;
      gap: 6px;
      margin-top: 2px;
      color: var(--mut);
      font-size: 14px;
      line-height: 20px;
      font-weight: 500;
    }
    .l ui-icon {
      width: 18px;
      height: 18px;
    }
    .go {
      grid-row: 3;
      align-self: end;
      display: grid;
      place-items: center;
      width: 32px;
      height: 32px;
      border-radius: 8px;
      background: var(--s2);
      color: var(--acc);
      transition:
        translate var(--t-move) var(--ease),
        background var(--t-move) var(--ease),
        color var(--t-move) var(--ease);
    }
    .go ui-icon {
      width: 18px;
      height: 18px;
      rotate: 180deg;
    }
    /* the things themselves, side by side, each on a small white tile that its white background melts into, or on its
       own coloured backdrop */
    .st {
      grid-row: 3;
      justify-self: end;
      align-self: end;
      display: flex;
      gap: 8px;
      margin-top: 12px;
    }
    .st ui-photo {
      flex: none;
      width: 64px;
      border-radius: 10px;
      --stage: linear-gradient(#fff, #fff);
      --blend: multiply;
      --fit: contain;
    }
    .st ui-photo:only-child {
      width: 80px;
    }
    /* no tiles: no room kept */
    :host(.none) {
      min-height: 0 !important;
    }
    @media (hover: hover) {
      .deal:hover {
        translate: 0 -2px;
        border-color: color-mix(in oklab, var(--ink) 16%, var(--x));
        box-shadow: var(--lift-l);
      }
      .deal:hover .go {
        translate: 2px 0;
        background: var(--acc);
        color: var(--on);
      }
    }
    @media (min-width: 1180px) {
      :host {
        display: grid;
        grid-template-columns: repeat(4, minmax(0, 1fr));
        overflow: visible;
        margin: 0;
        padding: 0;
        min-height: 184px;
      }
    }
  `,
})
export class Deals {
  private readonly words = injectWords();

  readonly cards = input.required<readonly Card[]>();

  protected readonly deals = computed<Deal[]>(() => {
    const all = this.cards().filter(shown);
    const first = all.map((c) => c.arrival.date).sort()[0];
    const day = all.find((c) => c.arrival.date === first)?.arrival.day;
    const tiles: Deal[] = [
      {
        look: 'a',
        title: this.words.t('Under ₹499'),
        line: this.words.t('Everyday things'),
        query: address({ ...NOTHING, q: 'under 499' }),
        cards: all.filter((c) => door(c) <= 499),
      },
      {
        look: 'b',
        title: this.words.t('Gifts under ₹999'),
        line: this.words.t('Gift ideas'),
        query: address({ ...NOTHING, q: 'gifts under 999' }),
        cards: all.filter((c) => door(c) > 499 && door(c) <= 999),
      },
      {
        look: 'c',
        title: this.words.t('₹1,000 and up'),
        line: this.words.t('Pay at the door'),
        query: address({ ...NOTHING, q: 'above 1000' }),
        cards: all.filter((c) => door(c) >= 1000),
      },
      {
        look: 'd',
        title: day ? this.words.t('Here by {day}', { day }) : this.words.t('Here soonest'),
        line: this.words.t('Fastest first'),
        query: address({ ...NOTHING, sort: 'fast' }),
        cards: all.filter((c) => c.arrival.date === first),
      },
    ];
    // three things a tile, and where it can, things that no tile before it shows
    const used = new Set<string>();
    return tiles
      .map((t) => {
        const cards = [...t.cards.filter((c) => !used.has(c.slug)), ...t.cards.filter((c) => used.has(c.slug))].slice(0, 3);
        cards.forEach((c) => used.add(c.slug));
        return { ...t, cards };
      })
      .filter((t) => t.cards.length);
  });
}
