import { afterRenderEffect, Component, computed, inject, linkedSignal, resource, viewChild } from '@angular/core';
import { type Card, type Choice, Messages, Rupees, Sheet } from 'ui';

import { Cart } from '../core/cart';
import { Shop } from '../core/shop';

/** The sizes of one colour, for a "+" on the wall of a product that comes in sizes. One press puts the size in. */
@Component({
  selector: 'shop-sizes',
  imports: [Sheet, Rupees],
  template: `
    <ui-sheet #sheet name="Choose a size" (closed)="cart.choosing.set(null)">
      @if (shown(); as card) {
        <p class="for">{{ card.name }}, {{ card.colour }}</p>
        @if (product.hasValue()) {
          <div class="sizes">
            @for (c of choices(); track c.id) {
              <button class="size" type="button" [attr.aria-disabled]="c.soldOut || null" (click)="pick(c)">
                <b>{{ c.size || 'One size' }}</b>
                <span>{{ c.soldOut ? 'Sold out' : c.left ? 'Only ' + c.left + ' left' : (c.price.door | rupees) }}</span>
              </button>
            }
          </div>
        } @else if (product.error()) {
          <p class="m">That did not work. Please try again.</p>
        } @else {
          <p class="m wait">One moment…</p>
        }
      }
    </ui-sheet>
  `,
  styles: `
    .for {
      margin: 16px 0 12px;
      font-weight: 500;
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
  protected readonly cart = inject(Cart);
  private readonly shop = inject(Shop);
  private readonly messages = inject(Messages);
  private readonly sheet = viewChild.required(Sheet);

  /** The product asked about, kept while the sheet slides away so it does not empty itself on the way out. */
  protected readonly shown = linkedSignal<Card | null, Card | null>({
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
    if (c.soldOut) {
      this.messages.say(`Size ${c.size} is sold out.`);
      return;
    }
    this.cart.choosing.set(null);
    this.cart.add(c.id);
  }
}
