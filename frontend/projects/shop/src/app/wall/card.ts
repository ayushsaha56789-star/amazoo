import { Component, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { type Card as CardView, Icon, isZero, Photo, Rupees } from 'ui';

import { Counter } from '../cart/counter';
import { Cart } from '../core/cart';
import { Pages } from '../core/pages';
import { Shop } from '../core/shop';
import { Heart } from '../wishlist/heart';

/** One product on the wall: the photo, the name, the price at the door, a heart that saves it, and a "+" that puts it in the cart. */
@Component({
  selector: 'shop-card',
  imports: [RouterLink, Photo, Rupees, Icon, Counter, Heart],
  template: `
    @let c = card();
    <a
      class="nm"
      [routerLink]="['/p', c.slug]"
      [queryParams]="chosen() && { colour: c.colour, size: chosen()?.size }"
      (click)="pages.photo.set(c.slug)"
      (pointerenter)="shop.prepareProduct(c.slug)"
      (pointerdown)="shop.prepareProduct(c.slug)"
    >
      <b>{{ c.name }}</b>
      <span class="pr"
        >{{ c.price.door | rupees }}
        <span
          >by {{ c.arrival.day
          }}@if (!isZero(c.price.delivery)) {<!---->, with {{ c.price.delivery | rupees }} delivery}</span
        ></span
      >
    </a>
    <div class="pic">
      @if (c.picture; as p) {
        <ui-photo
          [picture]="p"
          [sizes]="sizes()"
          [first]="first()"
          [style.view-transition-name]="pages.photo() === c.slug ? 'photo' : null"
        />
      }
      <shop-heart class="heart" [slug]="c.slug" [name]="c.name" [colour]="c.colour" [size]="chosen()?.size ?? ''" />
      @if (c.soldOut) {
        <span class="sold">Sold out</span>
      } @else {
        @if (c.variant; as v) {
          <shop-counter class="put" [variant]="v" [name]="c.name" />
        } @else {
          <!-- a thing in sizes: the + asks which size first -->
          <button
            class="put add"
            type="button"
            aria-haspopup="dialog"
            [attr.aria-label]="'Add ' + c.name + ' to the cart'"
            (click)="cart.choosing.set(c)"
            (pointerenter)="shop.prepareProduct(c.slug)"
          >
            <ui-icon name="plus" />
          </button>
        }
      }
    </div>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      position: relative;
      border-radius: var(--radius);
    }
    .pic {
      position: relative;
      order: -1;
    }
    .nm {
      display: block;
      text-decoration: none;
      padding-top: 10px;
    }
    .nm::after {
      content: '';
      position: absolute;
      inset: 0;
      z-index: 1;
      border-radius: var(--radius);
    }
    .nm:focus-visible {
      outline: 0;
    }
    .nm:focus-visible::after {
      outline: 2px solid var(--acc);
      outline-offset: 2px;
    }
    b {
      display: block;
      font-weight: 500;
      line-height: 20px;
    }
    .pr {
      font-weight: 700;
      font-size: 17px;
      line-height: 24px;
      display: block;
    }
    .pr span {
      font-weight: 400;
      font-size: 14px;
      color: var(--mut);
    }
    .put {
      position: absolute;
      z-index: 2;
      right: 8px;
      bottom: 8px;
    }
    .heart {
      position: absolute;
      z-index: 2;
      right: 8px;
      top: 8px;
    }
    .add {
      display: grid;
      place-items: center;
      width: var(--tap);
      height: var(--tap);
      border-radius: 50%;
      background: var(--s2);
      box-shadow: 0 1px 4px #0003;
      transition:
        transform var(--t-press) ease-out,
        background var(--t-press) ease-out;
    }
    .add:active {
      transform: scale(0.9);
    }
    @media (hover: hover) {
      .add:hover {
        background: var(--s3);
      }
    }
    .sold {
      position: absolute;
      z-index: 2;
      right: 8px;
      bottom: 8px;
      background: #fff;
      color: #0a0a0a;
      border-radius: var(--radius);
      padding: 6px 10px;
      font-size: 13px;
      line-height: 18px;
      font-weight: 600;
    }
  `,
})
export class Card {
  readonly card = input.required<CardView>();
  readonly sizes = input('(max-width: 640px) 46vw, (max-width: 820px) 31vw, (max-width: 1000px) 23vw, 235px');
  readonly first = input(false);
  readonly chosen = input<{ size?: string } | null>(null);

  protected readonly pages = inject(Pages);
  protected readonly shop = inject(Shop);
  protected readonly cart = inject(Cart);
  protected readonly isZero = isZero;
}
