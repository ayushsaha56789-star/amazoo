import { Component, inject } from '@angular/core';

import { Cart } from '../core/cart';
import { Picks } from '../picks/picks';
import { Lines } from './lines';
import { Total } from './total';
import { T } from '../words/t';

/** The cart as a page of its own, for a link or a new tab. The drawer shows the same. */
@Component({
  selector: 'shop-cart-page',
  imports: [Lines, Total, Picks, T],
  template: `
    <div class="in">
      <h1 class="d" tabindex="-1">{{ 'Cart' | t }}</h1>
      <div class="two">
        <shop-cart-lines />
        @if (cart.lines().length) {
          <aside class="panel"><shop-cart-total /></aside>
        }
      </div>
      <shop-picks />
    </div>
  `,
  styles: `
    .two {
      display: grid;
      grid-template-columns: 1fr 340px;
      gap: 32px;
      align-items: start;
    }
    aside {
      position: sticky;
      top: calc(var(--head) + 16px);
    }
    @media (max-width: 820px) {
      .two {
        grid-template-columns: 1fr;
        gap: 16px;
      }
      aside {
        position: static;
      }
    }
  `,
})
export class CartScreen {
  protected readonly cart = inject(Cart);
}
