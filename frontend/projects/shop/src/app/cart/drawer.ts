import { afterRenderEffect, Component, inject, viewChild } from '@angular/core';
import { NavigationStart, Router } from '@angular/router';
import { Sheet } from 'ui';

import { Cart } from '../core/cart';
import { Lines } from './lines';
import { Total } from './total';
import { T } from '../words/t';

/** The cart over the page, from the side or on a phone from the bottom, so shopping goes on where it was. */
@Component({
  selector: 'shop-cart-drawer',
  imports: [Sheet, Lines, Total, T],
  template: `
    <ui-sheet #sheet [name]="'Cart' | t" (closed)="cart.open.set(false)">
      @if (sheet.used()) {
        <shop-cart-lines />
      }
      @if (sheet.used() && cart.lines().length) {
        <shop-cart-total foot />
      }
    </ui-sheet>
  `,
})
export class Drawer {
  protected readonly cart = inject(Cart);
  private readonly sheet = viewChild.required(Sheet);

  constructor() {
    afterRenderEffect(() => (this.cart.open() ? this.sheet().open() : this.sheet().close()));
    inject(Router).events.subscribe((e) => e instanceof NavigationStart && this.cart.open.set(false));
  }
}
