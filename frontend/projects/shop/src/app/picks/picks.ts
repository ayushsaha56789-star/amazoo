import { Component, computed, inject, input, linkedSignal, resource } from '@angular/core';
import type { Picks as PickList } from 'ui';

import { Cart } from '../core/cart';
import { Picking } from '../core/picks';
import { Pin } from '../core/pin';
import { Shop } from '../core/shop';
import { Card } from '../wall/card';
import { injectWords, Tx } from '../words/t';

/**
 * Other things to look at, each row sliding sideways and saying why its things are there: next to a product first what
 * the shop's team chose to go with it, then what other shoppers often bought with it, then more of its department; next
 * to the cart the same for what is in it. It is something extra: while nothing fits, or the shop cannot be reached,
 * there is nothing at all.
 */
@Component({
  selector: 'shop-picks',
  host: { '[class.none]': '!rows().length' },
  imports: [Card, Tx],
  template: `
    @for (row of rows(); track row.reason) {
      <section [attr.aria-labelledby]="'picks-' + row.reason.toLowerCase()">
        <h2 class="h" [id]="'picks-' + row.reason.toLowerCase()">{{ row.title | tx }}</h2>
        @if (row.reason === 'CHOSEN') {
          <p class="m why">{{ chosenBy() }}</p>
        }
        <ul class="cards" [class.dim]="picks.isLoading()">
          @for (c of row.cards; track c.slug) {
            <li><shop-card [card]="c" sizes="(max-width: 524px) 42vw, 204px" /></li>
          }
        </ul>
      </section>
    }
  `,
  styles: `
    :host {
      display: grid;
      gap: clamp(24px, 4vw, 40px);
      margin-top: clamp(32px, 6vw, 64px);
    }
    :host(.none) {
      display: none;
    }
    section {
      animation: appear var(--t-page) ease-out both;
    }
    h2,
    ul {
      margin: 0;
    }
    .why {
      margin: 4px 0 0;
    }
    /* a row that slides from edge to edge of the screen, its first thing in line with the page */
    .cards {
      display: flex;
      gap: 12px;
      list-style: none;
      overflow-x: auto;
      overscroll-behavior-x: contain;
      scroll-snap-type: x mandatory;
      scroll-padding-inline: var(--pl, 0px) var(--pr, 0px);
      scrollbar-width: none;
      /* room for the shadows of the cards, which a sliding row would cut off; the margins give the room back */
      margin: 0 calc(-1 * var(--pr, 0px)) -12px calc(-1 * var(--pl, 0px));
      padding: 10px var(--pr, 0px) 26px var(--pl, 0px);
      transition: opacity var(--t-fade) ease-out;
    }
    /* with a mouse, a thin bar shows that there is more and slides the row */
    @media (hover: hover) and (pointer: fine) {
      .cards {
        scrollbar-width: thin;
      }
    }
    .cards > li {
      display: flex;
      flex: 0 0 clamp(150px, 42vw, 220px);
      scroll-snap-align: start;
    }
    shop-card {
      flex: 1;
    }
    .dim {
      opacity: 0.6;
    }
  `,
})
export class Picks {
  /** The product whose page this is; none next to the cart. */
  readonly slug = input<string | null>(null);

  private readonly picking = inject(Picking);
  private readonly cart = inject(Cart);
  private readonly pin = inject(Pin);
  private readonly shop = inject(Shop);
  private readonly words = injectWords();

  /**
   * Next to the cart, they come once there is something in it, and again for another PIN code, not with every change:
   * a thing put in the cart from a row stays where it is, under the hand.
   */
  private readonly filled = computed(() => !!this.cart.page()?.lines.length);

  /** Next to a product they come along with its page, so they show at once. */
  protected readonly picks = resource({
    id: 'picks',
    params: () => {
      const slug = this.slug();
      const pin = this.pin.code();
      return slug ? { slug, pin } : this.filled() ? { slug: '', pin } : undefined;
    },
    loader: ({ params, abortSignal }) =>
      params.slug ? this.picking.product(params.slug) : this.picking.cart(abortSignal),
  });

  /** The rows on the screen: those before stay while the next ones come, for the same product or cart. */
  protected readonly shown = linkedSignal<
    { slug: string | null; on: boolean; picks?: PickList },
    PickList | undefined
  >({
    source: () => ({
      slug: this.slug(),
      on: this.picks.status() !== 'idle',
      picks: this.picks.hasValue() ? this.picks.value() : undefined,
    }),
    computation: (now, before) =>
      now.on ? (now.picks ?? (before?.source.slug === now.slug ? before.value : undefined)) : undefined,
  });

  protected readonly rows = computed(() => this.shown()?.rows ?? []);

  /** Why the first row is there, in one line: people chose it, not a count of orders. */
  protected readonly chosenBy = computed(() => {
    const name = this.shop.info()?.name;
    if (this.slug()) {
      return name
        ? this.words.t('Chosen by the {name} team to go with this.', { name })
        : this.words.t('Chosen by our team to go with this.');
    }
    return name
      ? this.words.t('Chosen by the {name} team to go with what is in your cart.', { name })
      : this.words.t('Chosen by our team to go with what is in your cart.');
  });
}
