import { afterRenderEffect, Component, computed, inject, linkedSignal, resource, viewChild } from '@angular/core';
import { type Choice, Messages, Rupees, Sheet } from 'ui';

import { Alerts, named } from '../core/alerts';
import { Cart, type Choosing } from '../core/cart';
import { Shop } from '../core/shop';
import { Wishlist } from '../core/wishlist';
import { T, injectWords } from '../words/t';

/**
 * The sizes of one colour, for a "+" on the wall of a product that comes in sizes, or for "Choose size" of a saved
 * thing in the wishlist. One press puts the size in the cart, or moves the saved thing there in that size.
 */
@Component({
  selector: 'shop-sizes',
  imports: [Sheet, Rupees, T],
  template: `
    <ui-sheet #sheet [name]="'Choose a size' | t" (closed)="cart.choosing.set(null)">
      @if (shown(); as card) {
        <p class="for">{{ card.name }}, {{ card.colour }}</p>
        @if (card.moving) {
          <p class="m hint">{{ 'Press a size to move it to your cart.' | t }}</p>
        }
        @if (product.hasValue()) {
          <div class="sizes">
            @for (c of choices(); track c.id) {
              <button class="size" type="button" [attr.aria-disabled]="c.soldOut || null" (click)="pick(c)">
                <b>{{ c.size || ('One size' | t) }}</b>
                <span>{{ c.soldOut ? ('Sold out' | t) : c.left ? ('Only {left} left' | t: { left: c.left }) : (c.price.door | rupees) }}</span>
              </button>
            }
          </div>
        } @else if (product.error()) {
          <p class="m">{{ 'That did not work. Please try again.' | t }}</p>
        } @else {
          <p class="m wait">{{ 'One moment…' | t }}</p>
        }
      }
    </ui-sheet>
  `,
  styles: `
    .for {
      margin: 16px 0 12px;
      font-weight: 500;
    }
    .hint {
      margin: -8px 0 12px;
    }
    .sizes {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(96px, 1fr));
      gap: 8px;
      padding-bottom: 20px;
    }
    .size {
      display: grid;
      justify-items: center;
      gap: 2px;
      min-height: 64px;
      padding: 8px;
      border: 1px solid var(--bold);
      border-radius: var(--radius);
      background: var(--s2);
      transition:
        transform var(--t-press) ease-out,
        background var(--t-press) ease-out;
    }
    .size:active:not([aria-disabled]) {
      transform: scale(0.96);
    }
    .size[aria-disabled] {
      border-style: dashed;
      color: var(--mut);
      cursor: not-allowed;
    }
    .size span {
      font-size: 13px;
      color: var(--mut);
    }
    .wait {
      padding: 8px 0 24px;
      animation: wait 0.6s 0.3s ease-in-out infinite alternate both;
    }
    @media (hover: hover) {
      .size:hover:not([aria-disabled]) {
        background: var(--s3);
      }
    }
  `,
})
export class Sizes {
  private readonly words = injectWords();

  protected readonly cart = inject(Cart);
  private readonly wishlist = inject(Wishlist);
  private readonly shop = inject(Shop);
  private readonly messages = inject(Messages);
  private readonly alerts = inject(Alerts);
  private readonly sheet = viewChild.required(Sheet);

  /** The product asked about, kept while the sheet slides away so it does not empty itself on the way out. */
  protected readonly shown = linkedSignal<Choosing | null, Choosing | null>({
    source: this.cart.choosing,
    computation: (now, before) => now ?? before?.value ?? null,
  });

  protected readonly product = resource({
    params: () => this.shown()?.slug,
    loader: ({ params }) => this.shop.product(params),
  });

  protected readonly choices = computed(() => {
    const colour = this.shown()?.colour;
    return this.product.hasValue() ? this.product.value().choices.filter((c) => c.colour === colour) : [];
  });

  constructor() {
    afterRenderEffect(() => (this.cart.choosing() ? this.sheet().open() : this.sheet().close()));
  }

  protected pick(c: Choice): void {
    const card = this.shown();
    if (c.soldOut) {
      const tell = card ? { label: this.words.t('Tell me when it is back'), run: () => this.tell(card, c) } : undefined;
      this.messages.say(this.words.t('Size {size} is sold out.', { size: c.size }), tell);
      return;
    }
    const moving = card?.moving;
    // the sheet goes first, so that the message that follows shows on the page, once
    this.sheet().close();
    this.cart.choosing.set(null);
    if (moving) this.wishlist.move(moving, c.id, c.size);
    else this.cart.add(c.id);
  }

  /** "Tell me when it is back" for a size that is sold out: this sheet makes way for the one that asks. */
  private tell(card: Choosing, c: Choice): void {
    this.sheet().close();
    this.cart.choosing.set(null);
    this.alerts.open({ variant: c.id, name: named(card.name, card.colour, c.size) });
  }
}
