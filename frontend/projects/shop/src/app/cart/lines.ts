import { afterNextRender, Component, computed, ElementRef, inject, Injector, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { type CartLine, Photo, rupees, Rupees } from 'ui';

import { TellMe } from '../alerts/tell-me';
import { named } from '../core/alerts';
import { canHave, Cart } from '../core/cart';
import { Wishlist } from '../core/wishlist';
import { Counter } from './counter';
import { paise, text } from './money';
import { T, injectWords } from '../words/t';

/** How long a line that was taken out offers to come back. */
const UNDO = 6000;

interface Gone {
  line: CartLine;
  /** Where the line was, so it comes back in its place. */
  at: number;
  /** What the row says after the name: where the line went. */
  said: string;
  /** Puts the line back as it was. */
  undo: () => void;
  /** Undo was pressed: the line shows again while the server is told. */
  back: boolean;
  /** Every leaving is its own, so that a line that leaves, comes back and leaves again keeps its Undo the full time. */
  token: number;
}

/**
 * The things in the cart, each with what changed since it was put in. A thing taken out or saved for later leaves a
 * row that says where it went, with Undo.
 */
@Component({
  selector: 'shop-cart-lines',
  imports: [RouterLink, Photo, Rupees, Counter, TellMe, T],
  template: `
    @if (!cart.page()) {
      <p class="m wait">{{ 'One moment…' | t }}</p>
    } @else if (!rows().length) {
      <div class="none">
        <p class="h">{{ 'Your cart is empty.' | t }}</p>
        <p class="m">{{ 'Press + on anything you like, and it waits here for you.' | t }}</p>
        <a class="btn p" routerLink="/" (click)="leave()">{{ 'Go to the shop' | t }}</a>
      </div>
    } @else {
      <ul>
        @for (row of rows(); track row.line.variant) {
          @let l = row.line;
          <li [attr.data-v]="l.variant" animate.leave="going">
            @if (row.gone) {
              <div class="gone" animate.enter="appear">
                <span>{{ row.said }}</span>
                <button class="lk" type="button" (click)="back(l)">{{ 'Undo' | t }}</button>
              </div>
            } @else {
              <a class="pic" tabindex="-1" aria-hidden="true" [routerLink]="['/p', l.slug]" [queryParams]="kindParams(l)" (click)="leave()">
                @if (l.picture; as p) {
                  <ui-photo [picture]="p" sizes="72px" [quiet]="true" />
                }
              </a>
              <div class="what">
                <!-- the name and the kind are one link: big enough to press, and two kurtas in the cart are told apart -->
                <a class="nm" [routerLink]="['/p', l.slug]" [queryParams]="kindParams(l)" (click)="leave()">
                  <span class="t">{{ l.name }}<span class="unseen">,</span></span>
                  <span class="m">{{ l.colour }}@if (l.size) {<!---->{{ ', size {size}' | t: { size: l.size } }}}</span>
                </a>
                @if (l.seller; as seller) {
                  <span class="m">{{ 'Sold by {seller}' | t: { seller } }}</span>
                }
                @if (l.quantity > 1 && counted(l)) {
                  <span class="m">{{ '{each} each' | t: { each: (l.each | rupees) } }}</span>
                }
                @if (note(l); as n) {
                  <span class="warn">{{ n }}</span>
                }
                @if (l.stand === 'SOLD_OUT') {
                  <shop-tell-me class="later" [variant]="l.variant" [name]="named(l.name, l.colour, l.size)" />
                }
                @if (news(l); as n) {
                  <span class="news">{{ n }}</span>
                }
                @if (l.stand !== 'STOPPED') {
                  <button class="lk later" type="button" (click)="later(l, $index)">{{ 'Save for later' | t }}</button>
                }
              </div>
              <div class="end">
                @if (counted(l)) {
                  <b class="sum">{{ l.sum | rupees }}</b>
                  <shop-counter look="line" [variant]="l.variant" [name]="l.name" [most]="l.most" (out)="out(l, $index)" />
                } @else {
                  <button class="btn s" type="button" (click)="out(l, $index)">{{ 'Take out' | t }}</button>
                }
              </div>
            }
          </li>
        }
      </ul>
    }
  `,
  styles: `
    :host {
      display: block;
    }
    ul {
      list-style: none;
      margin: 0;
      padding: 0;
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
    .warn {
      color: var(--sig);
      font-weight: 600;
    }
    .news {
      font-weight: 600;
    }
    .end {
      display: flex;
      flex-direction: column;
      align-items: flex-end;
      justify-content: space-between;
      gap: 8px;
    }
    .sum {
      font-variant-numeric: tabular-nums;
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
    .later {
      align-self: start;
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
    @media (max-width: 400px) {
      li {
        grid-template-columns: 56px 1fr;
      }
      .pic {
        width: 56px;
      }
      .end {
        grid-column: 2;
        flex-direction: row;
        align-items: center;
      }
    }
  `,
})
export class Lines {
  private readonly words = injectWords();

  protected readonly cart = inject(Cart);
  private readonly wishlist = inject(Wishlist);
  private readonly host: ElementRef<HTMLElement> = inject(ElementRef);
  private readonly injector = inject(Injector);
  private readonly gone = signal<Gone[]>([]);
  private tokens = 0;

  /** The lines, with a row in place of each line just taken out. */
  protected readonly rows = computed(() => {
    const lines = this.cart.lines();
    const shown = new Set(lines.map((l) => l.variant));
    const rows = lines.map((line) => ({ line, gone: false, said: '' }));
    for (const g of this.gone()) {
      if (!shown.has(g.line.variant)) {
        rows.splice(Math.min(g.at, rows.length), 0, { line: g.line, gone: !g.back, said: g.said });
      }
    }
    return rows;
  });

  protected kindParams(l: CartLine): Record<string, string> {
    return l.size ? { colour: l.colour, size: l.size } : { colour: l.colour };
  }

  protected readonly named = named;

  /** Sold out or not sold any more: it stays, so it is not forgotten, but nothing of it is counted. */
  protected counted(l: CartLine): boolean {
    return l.stand === 'OK' || l.stand === 'FEW';
  }

  protected note(l: CartLine): string | null {
    switch (l.stand) {
      case 'SOLD_OUT':
        return this.words.t('Sold out since you put it in. It is not counted.');
      case 'STOPPED':
        return this.words.t('No longer sold. It is not counted.');
      case 'FEW':
        if (!l.left) return this.words.t('Fewer are left.');
        return l.left === 1 ? this.words.t('Only 1 left, so 1 is counted.') : this.words.t('Only {left} left, so {left} are counted.', { left: l.left });
      default:
        return l.left ? this.words.t('Only {left} left.', { left: l.left }) : null;
    }
  }

  /** A price that changed since the thing was put in, said both ways: the shop never changes a price quietly. */
  protected news(l: CartLine): string | null {
    if (!l.was || !this.counted(l)) return null;
    const less = paise(l.was) - paise(l.each);
    return less > 0
      ? this.words.t('{less} less than when you put it in.', { less: rupees(text(less)) })
      : this.words.t('The price went up from {was} to {each}.', { was: rupees(l.was), each: rupees(l.each) });
  }

  protected out(line: CartLine, at: number): void {
    this.cart.set(line.variant, 0);
    this.leaves(line, at, this.words.t('{name} was taken out.', { name: line.name }), () => this.cart.set(line.variant, canHave(line)));
  }

  /** "Save for later": the line moves to the wishlist, with its size. */
  protected later(line: CartLine, at: number): void {
    this.leaves(line, at, this.words.t('{name} was moved to your wishlist.', { name: line.name }), this.wishlist.later(line));
  }

  protected back(line: CartLine): void {
    this.gone().find((g) => g.line === line)?.undo();
    this.gone.update((all) => all.map((g) => (g.line === line ? { ...g, back: true } : g)));
    this.focus(line, '.nm');
  }

  protected leave(): void {
    this.cart.open.set(false);
  }

  /** The line turns into a row that says where it went, with Undo for a while. */
  private leaves(line: CartLine, at: number, said: string, undo: () => void): void {
    const token = ++this.tokens;
    this.gone.update((all) => [...all.filter((g) => g.line.variant !== line.variant), { line, at, said, undo, back: false, token }]);
    setTimeout(() => this.gone.update((all) => all.filter((g) => g.token !== token)), UNDO);
    this.focus(line, '.gone button');
  }

  /** The pressed button went away with its row: the focus goes to what took its place. */
  private focus(line: CartLine, selector: string): void {
    afterNextRender(
      () => this.host.nativeElement.querySelector<HTMLElement>(`li[data-v="${line.variant}"] ${selector}`)?.focus(),
      { injector: this.injector },
    );
  }
}
