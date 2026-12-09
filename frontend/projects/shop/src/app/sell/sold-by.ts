import { Component, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { type SoldBy as Seller, Stars } from 'ui';

import { T } from '../words/t';

/**
 * "Sold by: Test Crafts, Jaipur, Rajasthan" under a product, as the e-commerce rules ask: who sells it, with a link to
 * the page that says where they are and how to reach them, and the stars their buyers gave them, when some did. The
 * shop's own products link to the help page, which shows the shop's address and contacts as the owner wrote them.
 */
@Component({
  selector: 'shop-sold-by',
  imports: [RouterLink, Stars, T],
  template: `
    <p class="m sold">
      {{ 'Sold by' | t }}:
      @if (by().id; as id) {
        <a class="lk" [routerLink]="['/seller', id]">{{ by().name }}</a>@if (by().place) {<!---->, {{ by().place }}}
        @if (by().rating?.ratings; as n) {
          <span class="rated"><ui-stars [stars]="by().rating!.average" /> ({{ n }})</span>
        }
      } @else {
        <a class="lk" routerLink="/help">{{ by().name }}</a>
      }
    </p>
  `,
  styles: `
    .sold {
      margin: 12px 0 0;
    }
    .rated {
      white-space: nowrap;
      margin-left: 6px;
    }
  `,
})
export class SoldBy {
  /** Who sells the product: the shop itself has no number. */
  readonly by = input.required<Seller>();
}
