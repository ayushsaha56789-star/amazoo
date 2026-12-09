import { Component, computed, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { type Card as CardView, Icon, isZero, Photo, Rupees } from 'ui';

import { Counter } from '../cart/counter';
import { Cart } from '../core/cart';
import { Pages } from '../core/pages';
import { Shop } from '../core/shop';
import { Heart } from '../wishlist/heart';
import { T } from '../words/t';

/** Where each colour sits on the colour wheel (the hue of OKLCH), so that a thing stands on a soft tile of its own colour. */
const HUES: Record<string, number> = {
  red: 25, rose: 10, maroon: 15, wine: 15, coral: 35, rust: 45, clay: 50, orange: 55, brown: 60, tan: 70,
  mustard: 85, gold: 85, yellow: 95, olive: 115, lime: 125, green: 150, mint: 170, teal: 190, turquoise: 200,
  cyan: 205, sky: 235, blue: 260, navy: 265, indigo: 280, violet: 300, lavender: 300, purple: 305, lilac: 310,
  magenta: 335, pink: 355,
};
/** Black, white, grey, steel, iron: one of the shop's own colours, always the same one for the same thing. */
const SPARE = [350, 300, 190, 90, 40, 250];

/** "Sky blue" is blue, "Olive green" is green: the last word that is a colour counts. */
export function hueOf(colour: string, slug: string): number {
  const words = colour.toLowerCase().match(/[a-z]+/g) ?? [];
  const known = words.reverse().find((w) => Object.hasOwn(HUES, w));
  if (known) return HUES[known];
  let n = 0;
  for (const letter of slug) n = (n * 31 + letter.charCodeAt(0)) >>> 0;
  return SPARE[n % SPARE.length];
}

/** One product on the wall: the photo, the name, the price at the door, a heart that saves it, and a "+" that puts it in the cart. */
@Component({
  selector: 'shop-card',
  host: { '[style.--h]': 'hue()' },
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
        <span
          >{{ 'by {day}' | t: { day: c.arrival.day } }}@if (!isZero(c.price.delivery)) {<!---->{{ ', with {delivery} delivery' | t: { delivery: (c.price.delivery | rupees) } }}}</span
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
    /* a card that lifts towards the hand */
    :host {
      display: flex;
      flex-direction: column;
      position: relative;
      border-radius: var(--radius-l);
      background: var(--s2);
      padding: 8px 8px 14px;
      box-shadow: var(--lift);
      transition:
        transform var(--t-move) var(--ease),
        box-shadow var(--t-move) var(--ease);
      /* the photo's white melts into a soft tile of the thing's own colour (--h), deeper at the edges and at night */
      --stage: radial-gradient(
        circle at 50% 42%,
        light-dark(oklch(0.985 0.025 var(--h)), oklch(0.93 0.04 var(--h))),
        light-dark(oklch(0.9 0.08 var(--h)), oklch(0.8 0.09 var(--h)))
      );
      --blend: multiply;
      --fit: contain;
    }
    /* pointed at: it rises, glows in its own colour and comes a little closer */
    @media (hover: hover) {
      :host(:hover) {
        transform: translateY(-4px);
        box-shadow:
          var(--lift-l),
          0 16px 40px -12px oklch(0.72 0.16 var(--h) / 0.6);
        --zoom: 1.05;
      }
    }
    .pic {
      position: relative;
      order: -1;
    }
    .nm {
      display: block;
      text-decoration: none;
      padding: 12px 6px 0;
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
    b {
      display: block;
      font-weight: 500;
      line-height: 20px;
    }
    .pr {
      font-weight: 800;
      font-size: 19px;
      line-height: 26px;
      letter-spacing: -0.01em;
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
      box-shadow: var(--lift);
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
  protected readonly hue = computed(() => hueOf(this.card().colour, this.card().slug));
}
