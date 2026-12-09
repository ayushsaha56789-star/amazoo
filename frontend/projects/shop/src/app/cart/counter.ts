import {
  afterNextRender,
  Component,
  computed,
  DOCUMENT,
  ElementRef,
  inject,
  Injector,
  input,
  output,
} from '@angular/core';
import { Icon, Messages } from 'ui';

import { Cart } from '../core/cart';
import { Shop } from '../core/shop';
import { T, injectWords } from '../words/t';

/** A second tap this soon after the first one is the same wish, not a second mug. */
const SETTLE = 300;

/**
 * How many of one thing are in the cart, and the buttons to change it. With none in the cart it is one button, "+",
 * that widens into "− 1 +" when pressed. At 1 the "−" is a bin.
 * "round" sits on a photo, "wide" fills a row, "line" is for a line of the cart itself, which says nothing when a thing
 * is taken out: the line does that.
 */
@Component({
  selector: 'shop-counter',
  imports: [Icon, T],
  template: `
    @let n = quantity();
    @if (n === 0 && look() !== 'line') {
      <button
        class="add"
        type="button"
        [attr.aria-label]="look() === 'round' ? ('Add {name} to the cart' | t: { name: name() }) : null"
        (click)="add()"
      >
        <ui-icon name="plus" />
        @if (look() === 'wide') {
          {{ 'Add to cart' | t }}
        }
      </button>
    } @else {
      <div class="pill" role="group" [attr.aria-label]="'{name} in the cart' | t: { name: name() }" animate.enter="widen">
        <button
          class="less"
          type="button"
          [attr.aria-label]="n > 1 ? ('One less' | t) : ('Take it out' | t)"
          (click)="less()"
        >
          <ui-icon [name]="n > 1 ? 'minus' : 'bin'" />
        </button>
        <output aria-live="polite" [attr.aria-label]="'{name} in the cart' | t: { name: n }">
          @for (shown of [n]; track shown) {
            <span animate.enter="tick">{{ shown }}</span>
          }
          @if (look() === 'wide') {
            <span class="in">{{ 'in the cart' | t }}</span>
          }
        </output>
        <button
          class="more"
          type="button"
          [attr.aria-label]="n < top() ? ('One more' | t) : ('No more can be ordered' | t)"
          [attr.aria-disabled]="n >= top() || null"
          (click)="more()"
        >
          <ui-icon name="plus" />
        </button>
      </div>
    }
  `,
  host: { '[class]': 'look()' },
  styles: `
    :host {
      display: inline-flex;
      justify-content: flex-end;
    }
    :host(.wide) {
      display: flex;
    }
    button {
      display: grid;
      place-items: center;
      width: var(--tap);
      height: var(--tap);
      border-radius: 50%;
      flex: none;
      transition:
        transform var(--t-press) ease-out,
        background var(--t-press) ease-out;
    }
    button:active:not([aria-disabled]) {
      transform: scale(0.9);
    }
    button[aria-disabled] {
      opacity: 0.4;
      cursor: not-allowed;
    }
    .add {
      background: var(--s2);
      box-shadow: var(--lift);
    }
    :host(.wide) .add {
      width: 100%;
      height: 48px;
      border-radius: var(--round);
      display: inline-flex;
      gap: 8px;
      background: var(--acc) var(--brand);
      color: var(--on);
      font-weight: 600;
      box-shadow: 0 6px 18px -6px color-mix(in oklab, var(--acc) 70%, transparent);
    }
    .pill {
      display: flex;
      align-items: center;
      height: var(--tap);
      border-radius: calc(var(--tap) / 2);
      background: var(--s2);
      box-shadow: var(--lift);
    }
    :host(.line) .pill {
      box-shadow: none;
      border: 1px solid var(--bold);
    }
    :host(.wide) .pill {
      width: 100%;
      height: 48px;
      border-radius: var(--round);
      box-shadow: none;
      border: 1px solid var(--bold);
      justify-content: space-between;
    }
    output {
      display: grid;
      grid-auto-flow: column;
      align-items: center;
      gap: 6px;
      min-width: 24px;
      justify-content: center;
      font-weight: 700;
      font-variant-numeric: tabular-nums;
      overflow: hidden;
    }
    output > span:first-child {
      grid-area: 1 / 1;
    }
    .in {
      font-weight: 400;
      color: var(--mut);
    }
    .widen {
      animation: widen var(--t-chip) var(--ease);
    }
    .tick {
      animation: tick var(--t-number) var(--ease);
    }
    @keyframes widen {
      from {
        clip-path: inset(0 0 0 calc(100% - var(--tap)) round calc(var(--tap) / 2));
      }
      to {
        clip-path: inset(0 round calc(var(--tap) / 2));
      }
    }
    @keyframes tick {
      from {
        opacity: 0;
        transform: translateY(40%);
      }
    }
    @media (hover: hover) {
      button:hover:not([aria-disabled]) {
        background: var(--s3);
      }
      :host(.wide) .add:hover {
        background: var(--acc) var(--brand);
        box-shadow: 0 10px 24px -8px color-mix(in oklab, var(--acc) 80%, transparent);
      }
    }
  `,
})
export class Counter {
  /** The kind that goes in. Null while a size still has to be chosen: then "Add to cart" asks for it. */
  private readonly words = injectWords();

  readonly variant = input.required<number | null>();
  /** The name of the product, for the words a screen reader says and for "… was taken out". */
  readonly name = input.required<string>();
  /** How many may be ordered: fewer than usual when few are left. */
  readonly most = input<number | undefined>(undefined);
  readonly look = input<'round' | 'wide' | 'line'>('round');

  /** "line" only: the bin was pressed, and the line takes the thing out. */
  readonly out = output<void>();

  /** "Add to cart" was pressed before a size was chosen. */
  readonly ask = output<void>();

  private readonly cart = inject(Cart);
  private readonly shop = inject(Shop);
  private readonly messages = inject(Messages);
  private readonly document = inject(DOCUMENT);
  private readonly host: ElementRef<HTMLElement> = inject(ElementRef);
  private readonly injector = inject(Injector);
  private settled = 0;

  protected readonly quantity = computed(() => {
    const v = this.variant();
    return v === null ? 0 : this.cart.quantity(v);
  });
  private readonly usual = computed(() => this.shop.info()?.mostOfOne ?? 9);
  protected readonly top = computed(() => Math.min(this.most() ?? Infinity, this.usual()));

  protected add(): void {
    const v = this.variant();
    if (v === null) {
      this.ask.emit();
      return;
    }
    this.settled = performance.now() + SETTLE;
    this.cart.add(v);
    this.keepFocus('.more');
  }

  protected more(): void {
    const v = this.variant();
    if (v === null || performance.now() < this.settled) return;
    const top = this.top();
    if (this.quantity() >= top) {
      this.messages.say(top < this.usual() ? this.words.t('Only {top} left.', { top }) : this.words.t('{top} is the most of one thing in one order.', { top }));
      return;
    }
    this.cart.set(v, this.quantity() + 1);
  }

  protected less(): void {
    const v = this.variant();
    if (v === null || performance.now() < this.settled) return;
    const n = this.quantity();
    if (n > 1) {
      this.cart.set(v, n - 1);
    } else if (this.look() === 'line') {
      this.out.emit();
    } else {
      this.cart.remove(v, this.name());
      this.keepFocus('.add');
    }
  }

  /** The pressed button goes away: the one in its place takes the focus, so a keyboard stays where it was. */
  private keepFocus(selector: string): void {
    const host = this.host.nativeElement;
    if (!host.contains(this.document.activeElement)) return;
    afterNextRender(() => host.querySelector<HTMLElement>(selector)?.focus(), { injector: this.injector });
  }
}
