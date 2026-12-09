import { Component, computed, inject, input, signal } from '@angular/core';
import { Icon } from 'ui';

import { Wishlist } from '../core/wishlist';
import { T } from '../words/t';

/**
 * The heart: saves a product in one colour to the wishlist, and a second press takes it out. It fills when the thing
 * is saved, and is in the same place everywhere: on the photo of a product on the wall, and beside "Add to cart".
 * "round" sits on a photo and says what it does when pointed at; "labelled" stands beside a button and says it in
 * words: "Add to wishlist", then "In your wishlist".
 */
@Component({
  selector: 'shop-heart',
  imports: [Icon, T],
  template: `
    @if (look() === 'labelled') {
      <!-- the words change with the state, so they alone name it: no "pressed" on top -->
      <button type="button" [class.on]="saved()" [class.beat]="beat() && saved()" (click)="press()">
        <ui-icon name="heart" />
        <span>{{ saved() ? ('In your wishlist' | t) : ('Add to wishlist' | t) }}</span>
      </button>
    } @else {
      <button
        type="button"
        [class.on]="saved()"
        [class.beat]="beat() && saved()"
        [attr.aria-pressed]="saved()"
        [attr.aria-label]="'Save {name} to your wishlist' | t: { name: name() }"
        [title]="saved() ? ('In your wishlist' | t) : ('Add to wishlist' | t)"
        (click)="press()"
      >
        <ui-icon name="heart" />
      </button>
    }
  `,
  host: { '[class]': 'look()' },
  styles: `
    :host {
      display: inline-grid;
    }
    button {
      display: grid;
      place-items: center;
      width: var(--tap);
      height: var(--tap);
      border-radius: 50%;
      background: var(--s2);
      box-shadow: var(--lift);
      transition:
        transform var(--t-press) ease-out,
        background var(--t-press) ease-out,
        color var(--t-press) ease-out;
    }
    :host(.labelled) button {
      grid-auto-flow: column;
      justify-content: center;
      gap: 8px;
      width: 100%;
      height: 48px;
      padding: 0 16px;
      border-radius: var(--round);
      border: 1px solid var(--bold);
      box-shadow: none;
      font-weight: 600;
      white-space: nowrap;
    }
    button:active {
      transform: scale(0.9);
    }
    :host(.labelled) button:active {
      transform: scale(0.97);
    }
    :host(.round) .on,
    :host(.labelled) .on ui-icon {
      color: var(--love);
      --fill: currentColor;
    }
    ui-icon {
      width: 22px;
      height: 22px;
    }
    .beat ui-icon {
      animation: beat var(--t-number) var(--ease);
    }
    @keyframes beat {
      45% {
        transform: scale(1.3);
      }
    }
    @media (hover: hover) {
      button:hover {
        background: var(--s3);
      }
    }
  `,
})
export class Heart {
  readonly slug = input.required<string>();
  readonly name = input.required<string>();
  readonly colour = input.required<string>();
  /** The size that is chosen, if any: it is saved with the thing. */
  readonly size = input('');
  readonly look = input<'round' | 'labelled'>('round');

  private readonly wishlist = inject(Wishlist);
  protected readonly saved = computed(() => this.wishlist.saved(this.slug(), this.colour()));
  /** The heart was pressed here, so it beats once as it fills. One that was full already when the page came stays still. */
  protected readonly beat = signal(false);

  protected press(): void {
    this.beat.set(!this.saved());
    this.wishlist.toggle({ slug: this.slug(), name: this.name(), colour: this.colour(), size: this.size() });
  }
}
