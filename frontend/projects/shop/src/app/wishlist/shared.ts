import { Component, computed, DestroyRef, inject, input, RESPONSE_INIT } from '@angular/core';
import { Meta } from '@angular/platform-browser';
import { RouterLink } from '@angular/router';
import { Photo, Rupees, type SharedList, type SharedThing, Sentence } from 'ui';

import { Cart } from '../core/cart';
import { Sharing } from '../core/sharing';
import { rowId } from '../core/wishlist';
import { T, Tx, injectWords } from '../words/t';

/** What a row offers: into the cart as it is, a size to choose first, the cart it is in already, or nothing. */
type Action = 'add' | 'size' | 'cart' | null;

/** A link that shows nothing: it was stopped, or it has a mistake in it. */
@Component({
  selector: 'shop-list-gone',
  imports: [RouterLink, T],
  template: `
    <div class="in plain">
      <h1 class="d" tabindex="-1">{{ 'This list is not shared any more' | t }}</h1>
      <p class="m">{{ 'Whoever shared it may have stopped sharing it, or the link may have a mistake in it.' | t }}</p>
      <a class="btn p" routerLink="/">{{ 'Go to the shop' | t }}</a>
    </div>
  `,
  styleUrl: '../pages/plain.css',
})
export class ListGone {
  constructor() {
    const answer = inject(RESPONSE_INIT, { optional: true });
    if (answer) answer.status = 404;
  }
}

/**
 * A wishlist that somebody shared, as its link shows it to anybody: the things on it that are still sold, at today's
 * prices, and never who made it. Whoever looks puts them into a cart of their own. Search engines are asked to leave
 * the page out: a list is for the people its owner sent the link to.
 */
@Component({
  selector: 'shop-shared-list',
  imports: [RouterLink, Photo, Rupees, ListGone, T, Tx, Sentence],
  template: `
    @if (list(); as l) {
      <div class="in">
        <h1 class="d" tabindex="-1">{{ l.title || ('A wishlist' | t) }}</h1>
        @if (mine()) {
          <p class="m about">
            <ui-t [text]="'This is your list as others see it, without your name or your number. {0}' | t"><ng-template><a class="lk" routerLink="/wishlist">{{ 'Go to your wishlist' | t }}</a></ng-template></ui-t>
          </p>
        } @else {
          <p class="m about">{{ 'Somebody shared this list with you. The prices are today\\'s.' | t }}</p>
        }
        @if (!l.rows.length) {
          <div class="none">
            <p class="h">{{ 'There is nothing on this list right now.' | t }}</p>
            <a class="btn p" routerLink="/">{{ 'Go to the shop' | t }}</a>
          </div>
        } @else {
          <ul>
            @for (row of l.rows; track rowId(row)) {
              @let action = act(row);
              <li>
                <a
                  class="pic"
                  tabindex="-1"
                  aria-hidden="true"
                  [routerLink]="['/p', row.slug]"
                  [queryParams]="kind(row)"
                >
                  @if (row.picture; as p) {
                    <ui-photo [picture]="p" sizes="72px" [quiet]="true" />
                  }
                </a>
                <div class="what">
                  <a class="nm" [routerLink]="['/p', row.slug]" [queryParams]="kind(row)">
                    <span class="t">{{ row.name }}<span class="unseen">,</span></span>
                    <span class="m">{{ row.colour }}@if (row.size) {<!---->{{ ', size {size}' | t: { size: row.size } }}}</span>
                  </a>
                  <b class="pr">{{ row.variant ? (row.price | rupees) : ('from {price}' | t: { price: (row.price | rupees) }) }}</b>
                  @if (note(row); as n) {
                    <span class="note">{{ n | tx }}</span>
                  }
                  @if (action === 'cart') {
                    <span class="note">{{ 'In your cart.' | t }}</span>
                  }
                </div>
                <div class="end">
                  @switch (action) {
                    @case ('add') {
                      <button class="btn s" type="button" (click)="add(row)">{{ 'Add to cart' | t }}</button>
                    }
                    @case ('size') {
                      <button class="btn s" type="button" aria-haspopup="dialog" (click)="chooseSize(row)">
                        {{ row.size ? ('Choose another size' | t) : ('Choose size' | t) }}
                      </button>
                    }
                    @case ('cart') {
                      <button class="btn s" type="button" aria-haspopup="dialog" (click)="cart.open.set(true)">
                        {{ 'View cart' | t }}
                      </button>
                    }
                  }
                </div>
              </li>
            }
          </ul>
        }
      </div>
    } @else {
      <shop-list-gone />
    }
  `,
  styles: `
    :host {
      display: block;
    }
    .in {
      padding-block: clamp(20px, 4vw, 40px) 48px;
    }
    h1 {
      overflow-wrap: anywhere;
    }
    .about {
      max-width: 820px;
      margin: 4px 0 8px;
    }
    ul {
      list-style: none;
      margin: 0;
      padding: 0;
      max-width: 820px;
    }
    li {
      display: grid;
      grid-template-columns: 72px 1fr auto;
      gap: 12px;
      padding: 16px 0;
      border-bottom: 1px solid var(--line);
    }
    li:last-child {
      border-bottom: 0;
    }
    .pic {
      display: block;
      width: 72px;
    }
    .what {
      display: flex;
      flex-direction: column;
      gap: 2px;
      min-width: 0;
      font-size: 14px;
      line-height: 20px;
    }
    .nm {
      display: flex;
      flex-direction: column;
      gap: 2px;
      min-height: var(--tap);
      text-decoration: none;
    }
    .t {
      font-size: 16px;
      font-weight: 500;
      line-height: 22px;
      overflow-wrap: anywhere;
    }
    .pr {
      font-size: 16px;
      line-height: 24px;
      font-variant-numeric: tabular-nums;
    }
    .note {
      font-weight: 600;
    }
    .end {
      display: flex;
      align-items: center;
      gap: 8px;
      align-self: start;
    }
    .none {
      display: grid;
      justify-items: start;
      gap: 8px;
      padding: 24px 0;
    }
    .none .btn {
      margin-top: 8px;
    }
    @media (max-width: 560px) {
      li {
        grid-template-columns: 56px 1fr;
      }
      .pic {
        width: 56px;
      }
      .end {
        grid-column: 2;
      }
    }
  `,
})
export class SharedListScreen {
  /** The list, from the server: null for a link that shows nothing. */
  private readonly words = injectWords();

  readonly list = input.required<SharedList | null>();

  /** The end of the link, from the address. */
  readonly token = input.required<string>();

  protected readonly cart = inject(Cart);
  private readonly sharing = inject(Sharing);

  /** The shopper looks at their own list, as the people they sent the link to see it. */
  protected readonly mine = computed(() => this.sharing.sharing()?.token === this.token());

  protected readonly rowId = rowId;

  constructor() {
    const meta = inject(Meta);
    meta.updateTag({ name: 'robots', content: 'noindex' });
    inject(DestroyRef).onDestroy(() => meta.removeTag("name='robots'"));
  }

  protected kind(row: SharedThing): Record<string, string> {
    return row.size ? { colour: row.colour, size: row.size } : { colour: row.colour };
  }

  /** How it can be had today. */
  protected note(row: SharedThing): string | null {
    if (row.stand === 'SOLD_OUT') return row.size ? this.words.t('Size {size} is sold out.', { size: row.size }) : this.words.t('Sold out.');
    return row.left ? this.words.t('Only {left} left.', { left: row.left }) : null;
  }

  protected act(row: SharedThing): Action {
    if (row.variant && this.cart.quantity(row.variant)) return 'cart';
    if (row.stand === 'SOLD_OUT') return row.size ? 'size' : null;
    return row.variant ? 'add' : 'size';
  }

  protected add(row: SharedThing): void {
    if (row.variant) this.cart.add(row.variant);
  }

  /** The sizes open over the page; one press on a size puts the thing in the cart in that size. */
  protected chooseSize(row: SharedThing): void {
    this.cart.choosing.set({ slug: row.slug, name: row.name, colour: row.colour });
  }
}
