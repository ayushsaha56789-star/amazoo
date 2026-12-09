import { Component, computed, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { type Card, Icon, Photo } from 'ui';

import { address, NOTHING } from '../search/asked';
import { injectWords } from '../words/t';

/** A bold tile at the top of the front page: a short promise, a few of the things it holds, and a tap to see them all. */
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
      <a class="deal {{ d.look }}" routerLink="/" [queryParams]="d.query" info="stay">
        <span class="t">{{ d.title }}</span>
        <span class="l">{{ d.line }}</span>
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
      /* room below for the coloured shadows, which a sliding row would cut off; the margin gives the room back */
      margin: 0 calc(-1 * var(--pr)) -12px calc(-1 * var(--pl));
      padding: 8px var(--pr) 26px var(--pl);
      /* as high as the room kept for the tiles (home.css), also in the moment before they are drawn: nothing below moves */
      min-height: calc(184px + 8px + 26px);
      animation: appear var(--t-page) ease-out both;
    }
    /* the words on top across the whole tile, the things in a row below them; everything fits 184px high */
    .deal {
      flex: 0 0 min(80vw, 300px);
      scroll-snap-align: start;
      scroll-margin-inline: var(--pl);
      position: relative;
      isolation: isolate;
      overflow: hidden;
      display: grid;
      grid-template-columns: auto minmax(0, 1fr);
      grid-template-rows: auto auto 1fr;
      column-gap: 8px;
      min-height: 184px;
      padding: 18px 16px 14px 20px;
      border-radius: var(--radius-l);
      color: var(--tx);
      text-decoration: none;
      background: linear-gradient(135deg, var(--x), var(--y));
      box-shadow: 0 10px 20px -12px var(--y);
      transition:
        transform var(--t-move) var(--ease),
        box-shadow var(--t-move) var(--ease);
    }
    /* white words on every point of these sweeps read at 4.7 : 1 or more; the lemon one has dark words */
    .a {
      --x: #d43c22;
      --y: #d6246e;
      --tx: #fff;
    }
    .b {
      --x: #7c3aed;
      --y: #2563eb;
      --tx: #fff;
    }
    .c {
      --x: #0f766e;
      --y: #15803d;
      --tx: #fff;
    }
    .d {
      --x: #fde047;
      --y: #fbbf24;
      --tx: #1d1a16;
    }
    /* a soft shine in the top corner */
    .deal::before {
      content: '';
      position: absolute;
      z-index: -1;
      top: -45%;
      right: -25%;
      width: 75%;
      aspect-ratio: 1;
      border-radius: 50%;
      background: radial-gradient(closest-side, rgb(255 255 255 / 0.3), transparent);
    }
    .deal:focus-visible {
      outline: 3px solid var(--ink);
      outline-offset: 3px;
    }
    /* "Here by Wednesday", the longest, stays on one line on the narrowest tile at this size */
    .t {
      grid-column: 1 / -1;
      font-size: clamp(22px, 1.9vw, 24px);
      line-height: 1.12;
      font-weight: 800;
      letter-spacing: -0.02em;
    }
    .l {
      grid-column: 1 / -1;
      margin-top: 4px;
      font-size: 14px;
      line-height: 20px;
      font-weight: 600;
    }
    .go {
      grid-row: 3;
      align-self: end;
      display: grid;
      place-items: center;
      width: 36px;
      height: 36px;
      margin-bottom: 4px;
      border-radius: 50%;
      background: color-mix(in srgb, var(--tx) 18%, transparent);
      transition: translate var(--t-move) var(--ease);
    }
    .go ui-icon {
      width: 20px;
      height: 20px;
      rotate: 180deg;
    }
    /* the things themselves, like stickers on the tile, a little over each other */
    .st {
      grid-row: 3;
      justify-self: end;
      align-self: end;
      display: flex;
      align-items: flex-end;
      margin-top: 10px;
    }
    .st ui-photo {
      flex: none;
      width: 72px;
      margin-left: -22px;
      border-radius: 50%;
      border: 3px solid #fff;
      background: #fff;
      box-shadow: 0 8px 16px -8px rgb(0 0 0 / 0.5);
      --stage: linear-gradient(#fff, #fff);
      --fit: contain;
      rotate: -8deg;
      transition:
        rotate var(--t-move) var(--ease),
        translate var(--t-move) var(--ease);
    }
    .st ui-photo:first-child {
      margin-left: 0;
    }
    .st ui-photo:nth-child(2) {
      margin-bottom: 10px;
      rotate: 6deg;
    }
    .st ui-photo:nth-child(3) {
      rotate: -3deg;
    }
    .st ui-photo:only-child {
      width: 88px;
    }
    /* no tiles: no room kept */
    :host(.none) {
      min-height: 0 !important;
    }
    @media (hover: hover) {
      .deal:hover {
        transform: translateY(-3px);
        box-shadow: 0 14px 24px -12px var(--y);
      }
      .deal:hover .go {
        translate: 4px 0;
      }
      .deal:hover .st ui-photo:nth-child(1) {
        rotate: -16deg;
        translate: -4px 0;
      }
      .deal:hover .st ui-photo:nth-child(2) {
        rotate: 0deg;
        translate: 0 -4px;
      }
      .deal:hover .st ui-photo:nth-child(3) {
        rotate: 9deg;
        translate: 3px 0;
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
        line: this.words.t('Small price, big mood'),
        query: address({ ...NOTHING, q: 'under 499' }),
        cards: all.filter((c) => door(c) <= 499),
      },
      {
        look: 'b',
        title: this.words.t('Gifts under ₹999'),
        line: this.words.t('Birthday? Sorted.'),
        query: address({ ...NOTHING, q: 'gifts under 999' }),
        cards: all.filter((c) => door(c) > 499 && door(c) <= 999),
      },
      {
        look: 'c',
        title: this.words.t('₹1,000 and up'),
        line: this.words.t('Treat yourself, pay at the door'),
        query: address({ ...NOTHING, q: 'above 1000' }),
        cards: all.filter((c) => door(c) >= 1000),
      },
      {
        look: 'd',
        title: day ? this.words.t('Here by {day}', { day }) : this.words.t('Here soonest'),
        line: this.words.t('The fastest to your door'),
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
