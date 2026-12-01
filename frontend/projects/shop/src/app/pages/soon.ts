import { Component, computed, input } from '@angular/core';
import { RouterLink } from '@angular/router';

const TEXTS = {
  videos: ['Videos', 'Short videos of the products come in the next step of the build.'],
  wishlist: ['Wishlist', 'The wishlist comes together with the cart, in phase 2 of the build.'],
  orders: ['Orders', 'Orders come together with the checkout, in phase 3 of the build.'],
  cart: ['Cart', 'The cart comes in phase 2 of the build.'],
} as const;

/** A place of the shop that is not built yet. Every phase takes one of these away. */
@Component({
  selector: 'shop-soon',
  imports: [RouterLink],
  template: `
    <div class="in plain">
      <h1 class="d" tabindex="-1">{{ text()[0] }}</h1>
      <p class="m">{{ text()[1] }}</p>
      <a class="btn p" routerLink="/">Go to the shop</a>
    </div>
  `,
  styleUrl: './plain.css',
})
export class Soon {
  readonly page = input.required<keyof typeof TEXTS>();
  protected readonly text = computed(() => TEXTS[this.page()]);
}
