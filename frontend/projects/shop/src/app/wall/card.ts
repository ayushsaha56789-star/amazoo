import { Component, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { type Card as CardView, Icon, isZero, Photo, Rupees } from 'ui';

import { Counter } from '../cart/counter';
import { Cart } from '../core/cart';
import { Pages } from '../core/pages';
import { Shop } from '../core/shop';
import { Heart } from '../wishlist/heart';
import { T } from '../words/t';

/** One product on the wall: the photo, the name, the price at the door, a heart that saves it, and a "+" that puts it in the cart. */
@Component({
  selector: 'shop-card',
  imports: [RouterLink, Photo, Rupees, Icon, Counter, Heart, T],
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
        @if (isZero(c.price.delivery)) {
          <span class="free"><ui-icon name="van" />{{ 'Free delivery by {day}' | t: { day: c.arrival.day } }}</span>
        } @else {
          <span
            ><ui-icon name="van" />{{ 'by {day}' | t: { day: c.arrival.day } }}{{ ', with {delivery} delivery' | t: { delivery: (c.price.delivery | rupees) } }}</span
          >
        }</span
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
        <span class="sold">{{ 'Sold out' | t }}</span>
      } @else {
        @if (c.variant; as v) {
          <shop-counter class="put" [variant]="v" [name]="c.name" />
        } @else {
          <!-- a thing in sizes: the + asks which size first -->
          <button
            class="put add"
            type="button"
            aria-haspopup="dialog"
            [attr.aria-label]="'Add {name} to the cart' | t: { name: c.name }"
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
    /* a white card with a thin line; the photo on a calm grey tile; pointed at, it lifts a little on a soft shadow */
    :host {
      display: flex;
      flex-direction: column;
      position: relative;
      border-radius: var(--radius-l);
      background: var(--s2);
      color: var(--ink);
      padding: 8px 8px 12px;
      border: 1px solid var(--line);
      transition:
        translate var(--t-move) var(--ease),
        box-shadow var(--t-move) var(--ease),
        border-color var(--t-move) var(--ease);
      /* the photo's white melts into the grey tile under it */
      --stage: linear-gradient(light-dark(#f4f2f8, #ecebf0), light-dark(#f4f2f8, #ecebf0));
      --blend: multiply;
      --fit: contain;
    }
    @media (hover: hover) {
      :host(:hover) {
        translate: 0 -2px;
        border-color: transparent;
        box-shadow: var(--hard-l);
        --zoom: 1.03;
      }
    }
    /* coming into the screen, it rises a little into its place: it only slides, never shrinks, so that its buttons stay
       as big as a finger */
    @supports (animation-timeline: view()) {
      @media (prefers-reduced-motion: no-preference) {
        :host {
          animation: come linear both;
          animation-timeline: view();
          animation-range: entry 0% entry 50%;
        }
      }
    }
    @keyframes come {
      from {
        translate: 0 12px;
      }
    }
    .pic {
      position: relative;
      order: -1;
      border-radius: calc(var(--radius-l) - 8px);
      /* clips the photo to the frame; no stacking of its own, so the heart and the + stay above the link of the card */
      overflow: hidden;
    }
    .pic ui-photo {
      border-radius: 0;
    }
    /* the words fill the card down to its foot, and the price stands at the bottom: in a row of cards the prices are on
       one line, also beside a name on two lines */
    .nm {
      flex: 1 0 auto;
      display: flex;
      flex-direction: column;
      text-decoration: none;
      padding: 12px 4px 0;
    }
    /* the large card of the front page grows its photo instead */
    :host(.big) .nm {
      flex-grow: 0;
    }
    @media (min-width: 821px) and (max-width: 1000px) {
      :host(.wide) .nm {
        flex-grow: 0;
      }
    }
    .nm::after {
      content: '';
      position: absolute;
      inset: 0;
      z-index: 1;
      border-radius: var(--radius-l);
    }
    .nm:focus-visible {
      outline: 0;
    }
    .nm:focus-visible::after {
      outline: 2px solid var(--acc);
      outline-offset: 2px;
    }
    /* the name on two lines at most */
    b {
      display: -webkit-box;
      -webkit-box-orient: vertical;
      -webkit-line-clamp: 2;
      line-clamp: 2;
      overflow: hidden;
      font-weight: 400;
      font-size: 15px;
      line-height: 20px;
    }
    .pr {
      display: block;
      margin-top: auto;
      padding-top: 6px;
      font-family: var(--display);
      font-weight: 600;
      font-size: 20px;
      line-height: 28px;
      letter-spacing: -0.01em;
      font-variant-numeric: tabular-nums;
    }
    /* when it comes and what delivery costs: a line under the price, with the van */
    .pr span {
      display: block;
      margin-top: 2px;
      padding-left: 22px;
      text-indent: -22px;
      color: var(--good);
      font-family: var(--body);
      font-weight: 500;
      font-size: 13px;
      line-height: 18px;
      letter-spacing: 0;
      text-wrap: balance;
    }
    /* nothing to pay for delivery: said in so many words */
    .pr .free {
      font-weight: 600;
    }
    .pr span ui-icon {
      display: inline-block;
      width: 16px;
      height: 16px;
      margin-right: 6px;
      vertical-align: -3px;
      text-indent: 0;
    }
    /* the heart and the +, white on the photo with a soft shadow, by day and at night (they read these colours) */
    .put,
    .heart {
      --s2: #fff;
      --s3: #f4f2f8;
      --ink: #17102b;
      --mut: #585366;
      --edge: #e6e3ee;
      --lift: 0 1px 2px rgb(23 16 43 / 0.12), 0 0 0 1px rgb(23 16 43 / 0.06);
      color: #17102b;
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
      background: #fff;
      color: #17102b;
      box-shadow: var(--lift);
      transition:
        transform var(--t-press) var(--ease),
        background var(--t-press) var(--ease),
        color var(--t-press) var(--ease);
    }
    .add:active {
      transform: scale(0.94);
    }
    @media (hover: hover) {
      .add:hover {
        background: #5b2eff;
        color: #fff;
      }
    }
    .sold {
      position: absolute;
      z-index: 2;
      right: 8px;
      bottom: 8px;
      background: #fff;
      color: #585366;
      border-radius: 6px;
      box-shadow: var(--lift);
      padding: 4px 8px;
      font-size: 13px;
      line-height: 18px;
      font-weight: 500;
    }
    /* sold out: the photo goes quiet and the price steps back, so the eye goes to what can be bought */
    :host(.out) ui-photo {
      opacity: 0.55;
      filter: grayscale(1);
    }
    :host(.out) .pr {
      color: var(--mut);
    }
    @media (max-width: 640px) {
      .pr {
        font-size: 18px;
        line-height: 24px;
      }
    }
  `,
  host: { '[class.out]': 'card().soldOut' },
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
