import {
  afterNextRender,
  Component,
  computed,
  effect,
  ElementRef,
  inject,
  Injector,
  signal,
  untracked,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { Icon, Photo, rupees, Rupees, type WishRow } from 'ui';

import { paise, text } from '../cart/money';
import { TellMe } from '../alerts/tell-me';
import { named } from '../core/alerts';
import { Cart } from '../core/cart';
import { rowId, Wishlist } from '../core/wishlist';
import { ShareList } from './share';
import { T, Tx, injectWords } from '../words/t';

/** How long a thing that was taken out offers to come back. */
const UNDO = 6000;

interface Gone {
  readonly row: WishRow;
  /** Where the row was, so it comes back in its place. */
  readonly at: number;
  /** Every taking out is its own, so that one taken out, put back and taken out again keeps its Undo the full time. */
  readonly token: number;
}

/** The one thing a row offers, besides taking it out. */
type Action = 'move' | 'size' | 'cart' | 'similar' | null;

interface Shown {
  readonly id: string;
  readonly row: WishRow;
  /** Taken out just now: the row offers Undo for a while. */
  readonly gone: boolean;
  readonly action: Action;
}

/**
 * The wishlist: everything saved with the heart, newest first, at today's price and with what changed since it was
 * saved. Each thing moves to the cart with one press, or all of them with one, and goes back with Undo.
 */
@Component({
  selector: 'shop-wishlist',
  imports: [RouterLink, Icon, Photo, Rupees, TellMe, ShareList, T, Tx],
  template: `
    <div class="in">
      <div class="top">
        <h1 class="d" tabindex="-1">{{ 'Wishlist' | t }}</h1>
        <shop-share [things]="wishlist.rows().length" />
        @if (movable().length > 1) {
          <button class="btn s" type="button" animate.enter="appear" (click)="moveAll()">{{ 'Move all to cart' | t }}</button>
        }
      </div>
      @if (!wishlist.page()) {
        <p class="m wait">{{ 'One moment…' | t }}</p>
      } @else if (!rows().length) {
        <div class="none">
          <p class="h">{{ 'Nothing saved yet.' | t }}</p>
          <p class="m">{{ 'Tap the heart on anything you like. It will wait for you here.' | t }}</p>
          <a class="btn p" routerLink="/">{{ 'Go to the shop' | t }}</a>
        </div>
      } @else {
        <ul>
          @for (r of rows(); track r.id) {
            @let row = r.row;
            <li [attr.data-id]="r.id" animate.leave="going">
              @if (r.gone) {
                <div class="gone" animate.enter="appear">
                  <span>{{ '{name} was taken out.' | t: { name: row.name } }}</span>
                  <button class="lk" type="button" (click)="back(row)">{{ 'Undo' | t }}</button>
                </div>
              } @else {
                <a class="pic" tabindex="-1" aria-hidden="true" [routerLink]="['/p', row.slug]" [queryParams]="kind(row)">
                  @if (row.picture; as p) {
                    <ui-photo [picture]="p" sizes="72px" [quiet]="true" />
                  }
                </a>
                <div class="what">
                  <!-- the name and the kind are one link: big enough to press, and two colours of one thing are told apart -->
                  <a class="nm" [routerLink]="['/p', row.slug]" [queryParams]="kind(row)">
                    <span class="t">{{ row.name }}<span class="unseen">,</span></span>
                    <span class="m">{{ row.colour }}@if (row.size) {<!---->{{ ', size {size}' | t: { size: row.size } }}}</span>
                  </a>
                  @if (row.price; as price) {
                    <b class="pr">{{ row.variant ? (price | rupees) : ('from {price}' | t: { price: (price | rupees) }) }}</b>
                  }
                  @if (news(row); as n) {
                    <span class="news">{{ n }}</span>
                  }
                  @if (note(row); as n) {
                    <span class="note">{{ n | tx }}</span>
                  }
                  @if (row.stand === 'SOLD_OUT' && row.variant) {
                    <shop-tell-me class="tell" [variant]="row.variant" [name]="named(row.name, row.colour, row.size)" />
                  }
                  @if (r.action === 'cart') {
                    <span class="note">{{ 'In your cart.' | t }}</span>
                  }
                </div>
                <div class="end">
                  @switch (r.action) {
                    @case ('move') {
                      <button class="btn s" type="button" (click)="move(row, $index)">{{ 'Move to cart' | t }}</button>
                    }
                    @case ('size') {
                      <button class="btn s" type="button" aria-haspopup="dialog" (click)="chooseSize(row, $index)">
                        {{ row.size ? ('Choose another size' | t) : ('Choose size' | t) }}
                      </button>
                    }
                    @case ('cart') {
                      <button class="btn s" type="button" aria-haspopup="dialog" (click)="cart.open.set(true)">{{ 'View cart' | t }}</button>
                    }
                    @case ('similar') {
                      <a class="btn s" routerLink="/" [queryParams]="{ q: row.name }">{{ 'Show similar things' | t }}</a>
                    }
                  }
                  <button
                    class="ib bin"
                    type="button"
                    [attr.aria-label]="'Take {name} out of the wishlist' | t: { name: row.name }"
                    (click)="out(row, $index)"
                  >
                    <ui-icon name="bin" />
                  </button>
                </div>
              }
            </li>
          }
        </ul>
      }
    </div>
  `,
  styles: `
    :host {
      display: block;
    }
    .in {
      padding-block: clamp(20px, 4vw, 40px) 48px;
    }
    .top {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 8px 16px;
      max-width: 820px;
      margin-bottom: 8px;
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
      overflow: hidden;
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
    .tell {
      align-self: start;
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
    .news,
    .note {
      font-weight: 600;
    }
    .end {
      display: flex;
      align-items: center;
      gap: 8px;
      align-self: start;
    }
    .gone {
      grid-column: 1 / -1;
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
      min-height: var(--tap);
    }
    .gone .lk {
      /* a long name wraps, and Undo stays whole */
      flex: none;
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
    .wait {
      padding: 24px 0;
      animation: wait 0.6s 0.3s ease-in-out infinite alternate both;
    }
    .appear {
      animation: appear var(--t-fade) ease-out;
    }
    .going {
      animation: going var(--t-move) var(--ease) forwards;
    }
    @keyframes going {
      from {
        max-height: 200px;
      }
      to {
        max-height: 0;
        padding-block: 0;
        opacity: 0;
      }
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
      .bin {
        margin-left: auto;
      }
    }
  `,
})
export class WishlistScreen {
  private readonly words = injectWords();

  protected readonly wishlist = inject(Wishlist);
  protected readonly cart = inject(Cart);
  private readonly host: ElementRef<HTMLElement> = inject(ElementRef);
  private readonly injector = inject(Injector);
  private readonly gone = signal<Gone[]>([]);
  private tokens = 0;
  /** "Choose size" was pressed on this row. */
  private choosing: { id: string; at: number } | null = null;

  /** The saved things, with a row in place of each thing just taken out. */
  protected readonly rows = computed(() => {
    const rows: Shown[] = this.wishlist.rows().map((row) => ({ id: rowId(row), row, gone: false, action: this.action(row) }));
    const shown = new Set(rows.map((r) => r.id));
    for (const g of this.gone()) {
      const id = rowId(g.row);
      if (!shown.has(id)) rows.splice(Math.min(g.at, rows.length), 0, { id, row: g.row, gone: true, action: null });
    }
    return rows;
  });

  /** The things that can go into the cart as they are: their kind is known, and they are not in it yet. */
  protected readonly movable = computed(() => this.rows().filter((r) => r.action === 'move'));

  constructor() {
    // once its size is chosen the thing moves to the cart, and when the sheet has given back the focus, it goes on to
    // the next row: the row it came from is on its way out
    effect(() => {
      if (this.cart.choosing()) return;
      const was = this.choosing;
      this.choosing = null;
      if (!was || untracked(this.rows).some((r) => r.id === was.id)) return;
      setTimeout(() => this.focusNext(was.at));
    });
  }

  protected readonly named = named;

  protected kind(row: WishRow): Record<string, string> {
    return row.size ? { colour: row.colour, size: row.size } : { colour: row.colour };
  }

  /** How it can be had today. */
  protected note(row: WishRow): string | null {
    switch (row.stand) {
      case 'STOPPED':
        return this.words.t('No longer sold.');
      case 'SOLD_OUT':
        return row.size ? this.words.t('Size {size} is sold out.', { size: row.size }) : this.words.t('Sold out.');
      default:
        return row.left ? this.words.t('Only {left} left.', { left: row.left }) : null;
    }
  }

  /** A price that changed since the thing was saved, said both ways: the shop never changes a price quietly. */
  protected news(row: WishRow): string | null {
    if (!row.was || !row.price) return null;
    const less = paise(row.was) - paise(row.price);
    return less > 0
      ? this.words.t('{less} less than when you saved it.', { less: rupees(text(less)) })
      : this.words.t('The price went up from {was} to {price}.', { was: rupees(row.was), price: rupees(row.price) });
  }

  protected move(row: WishRow, at: number): void {
    if (!row.variant) return;
    this.wishlist.move(row, row.variant, row.size);
    afterNextRender(() => this.focusNext(at), { injector: this.injector });
  }

  /** The button goes away with the things it moved: the focus goes to the first thing left, or to the heading. */
  protected moveAll(): void {
    this.wishlist.moveAll(this.movable().map((r) => r.row));
    afterNextRender(() => this.focusNext(0), { injector: this.injector });
  }

  /** The sizes open over the page; one press on a size moves the thing to the cart in that size. */
  protected chooseSize(row: WishRow, at: number): void {
    this.choosing = { id: rowId(row), at };
    this.cart.choosing.set({ slug: row.slug, name: row.name, colour: row.colour, moving: row });
  }

  protected out(row: WishRow, at: number): void {
    const id = rowId(row);
    const token = ++this.tokens;
    this.wishlist.set(row, false);
    this.gone.update((all) => [...all.filter((g) => rowId(g.row) !== id), { row, at, token }]);
    setTimeout(() => this.gone.update((all) => all.filter((g) => g.token !== token)), UNDO);
    afterNextRender(() => this.focus(id, '.gone button'), { injector: this.injector });
  }

  protected back(row: WishRow): void {
    const id = rowId(row);
    // without a size the server keeps the one it had
    this.wishlist.set({ ...row, size: '' }, true);
    this.gone.update((all) => all.filter((g) => rowId(g.row) !== id));
    afterNextRender(() => this.focus(id, '.nm'), { injector: this.injector });
  }

  private action(row: WishRow): Action {
    if (row.stand === 'STOPPED') return 'similar';
    if (row.variant && this.cart.quantity(row.variant)) return 'cart';
    if (row.stand === 'SOLD_OUT') return row.size ? 'size' : null;
    return row.variant ? 'move' : 'size';
  }

  /** The row that was pressed went away: the focus goes to the one that took its place, or to the heading. */
  private focusNext(at: number): void {
    const rows = this.rows();
    const next = rows[at] ?? rows[at - 1];
    if (next) this.focus(next.id, next.gone ? '.gone button' : '.nm');
    else this.host.nativeElement.querySelector<HTMLElement>('h1')?.focus();
  }

  private focus(id: string, selector: string): void {
    this.host.nativeElement.querySelector<HTMLElement>(`li[data-id="${CSS.escape(id)}"] ${selector}`)?.focus();
  }
}
