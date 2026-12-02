import { Component, computed, inject, input, linkedSignal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { StockRow } from 'ui';
import { Messages } from 'ui';

import { mistake, money, readRupees, stateName } from '../catalogue/words';
import { FormState } from '../core/forms';
import { Server } from '../core/server';
import { Staff } from '../core/staff';

let made = 0;

/** The colour and the size of one line, such as "Blue, size M". */
export function sizeName(colour: string, size: string): string {
  return [colour, size && `size ${size}`].filter(Boolean).join(', ') || 'One size';
}

/** A price as it stands in a box to change it: "1299" or "49.50". */
export const priceText = (price: number | undefined): string =>
  price === undefined ? '' : Number.isInteger(price) ? String(price) : price.toFixed(2);

/**
 * One size or colour on the stock page: its price and how many are on the shelf. Who works on prices changes the price,
 * who works on products changes the stock; the rest is shown as text.
 */
@Component({
  selector: 'li[adminStockLine]',
  imports: [RouterLink],
  template: `
    <form class="line" novalidate (submit)="save($event)">
      <div class="what">
        <a class="lk name" [routerLink]="['/products', now().product]">{{ now().name }}</a>
        <span>{{ which() }}</span>
        <span class="m">SKU <span class="code">{{ now().sku }}</span></span>
        @if (now().state !== 'live') {
          <span class="m">{{ state() }}</span>
        }
        @if (now().left === 0) {
          <span class="badge gone">Gone</span>
        } @else if (now().few) {
          <span class="badge">Running low</span>
        }
      </div>

      <div class="field">
        @if (mayPrice()) {
          <label class="l" [for]="id + '-price'">Price, ₹<span class="unseen"> for {{ named() }}</span></label>
          <input
            class="field-in"
            name="price"
            inputmode="decimal"
            autocomplete="off"
            [id]="id + '-price'"
            [value]="price()"
            [attr.aria-invalid]="form.at('price') ? true : null"
            [attr.aria-describedby]="(form.at('price') ? id + '-price-error ' : '') + id + '-mrp'"
          />
        } @else {
          <span class="l">Price</span>
          <span class="shown">{{ now().price === undefined ? 'Not set' : money(now().price!) }}</span>
        }
        <p class="hint" [id]="id + '-mrp'">{{ mrp() }}</p>
        @if (form.at('price'); as said) {
          <p class="err" [id]="id + '-price-error'">{{ said }}</p>
        }
      </div>

      <div class="field">
        @if (mayStock()) {
          <label class="l" [for]="id + '-left'">In stock<span class="unseen"> of {{ named() }}</span></label>
          <input
            class="field-in"
            name="left"
            inputmode="numeric"
            autocomplete="off"
            [id]="id + '-left'"
            [value]="now().left"
            [attr.aria-invalid]="form.at('left') ? true : null"
            [attr.aria-describedby]="form.at('left') ? id + '-left-error' : null"
          />
        } @else {
          <span class="l">In stock</span>
          <span class="shown">{{ now().left.toLocaleString('en-IN') }}</span>
        }
        @if (form.at('left'); as said) {
          <p class="err" [id]="id + '-left-error'">{{ said }}</p>
        }
      </div>

      @if (mayPrice() || mayStock()) {
        <div class="go">
          <button class="btn s" [disabled]="form.busy()">Save<span class="unseen"> {{ named() }}</span></button>
        </div>
      }
      @if (form.general(); as said) {
        <p class="err all" role="alert">{{ said }}</p>
      }
    </form>
  `,
  styles: `
    :host {
      display: block;
    }
    .line {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: 8px 16px;
      align-items: start;
    }
    .what,
    .all {
      grid-column: 1 / -1;
    }
    .what {
      display: flex;
      flex-wrap: wrap;
      align-items: baseline;
      gap: 2px 12px;
    }
    .name {
      flex-basis: 100%;
      font-weight: 600;
    }
    .shown {
      display: flex;
      align-items: center;
      min-height: 48px;
    }
    .go {
      grid-column: 1 / -1;
    }
    .badge {
      padding: 0 8px;
      border: 1px solid var(--bold);
      border-radius: 999px;
      font-size: 13px;
      font-weight: 600;
      line-height: 22px;
    }
    .gone {
      border-color: var(--acc);
      background: var(--acc);
      color: var(--on);
    }
    @media (min-width: 760px) {
      .line {
        grid-template-columns: minmax(0, 1fr) 150px 120px auto;
      }
      .what {
        grid-column: auto;
        align-self: center;
      }
      .go {
        grid-column: auto;
        padding-top: 28px;
      }
    }
  `,
})
export class StockLine {
  readonly row = input.required<StockRow>({ alias: 'adminStockLine' });

  private readonly server = inject(Server);
  private readonly staff = inject(Staff);
  private readonly messages = inject(Messages);

  protected readonly id = `stock-${++made}`;
  protected readonly money = money;
  protected readonly form = new FormState();
  /** The line as the server last told it: after a change, the answer to it. */
  protected readonly now = linkedSignal(() => this.row());
  protected readonly mayPrice = computed(() => this.staff.may('PRICES'));
  protected readonly mayStock = computed(() => this.staff.may('PRODUCTS'));
  protected readonly which = computed(() => sizeName(this.now().colour, this.now().size));
  protected readonly named = computed(() => `${this.now().name}, ${this.which()}`);
  protected readonly state = computed(() => stateName(this.now().state));
  protected readonly price = computed(() => priceText(this.now().price));
  protected readonly mrp = computed(() => {
    const { mrp, price } = this.now();
    if (mrp === undefined) return 'No MRP yet';
    const off = price === undefined ? 0 : Math.floor((1 - price / mrp) * 100);
    return off >= 1 ? `MRP ${money(mrp)}, ${off}% off` : `MRP ${money(mrp)}`;
  });

  protected async save(event: Event): Promise<void> {
    const row = this.now();
    let changed = false;
    const done = await this.form.send(event, async (v) => {
      // both are checked before either is sent
      let price: number | undefined;
      if (this.mayPrice()) {
        const typed = readRupees(v.text('price'));
        if (Number.isNaN(typed)) {
          throw mistake('price', 'Please write the price in rupees, such as 1299 or 1299.50.');
        }
        if (typed === null && row.price !== undefined) throw mistake('price', 'Please give a price.');
        if (typed !== null && typed !== row.price) price = typed;
      }
      let left: number | undefined;
      if (this.mayStock()) {
        const typed = v.text('left').replace(/[,\s]/g, '');
        if (!/^\d{1,7}$/.test(typed)) {
          throw mistake('left', 'Please write how many are in stock as a whole number, such as 25.');
        }
        if (Number(typed) !== row.left) left = Number(typed);
      }
      if (price !== undefined) {
        this.now.set(await this.server.send<StockRow>('PUT', `/api/admin/prices/${row.variant}`, { price }));
        changed = true;
      }
      if (left !== undefined) {
        this.now.set(await this.server.send<StockRow>('PUT', `/api/admin/stock/${row.variant}`, { left }));
        changed = true;
      }
    });
    if (done) this.messages.say(changed ? `Saved: ${this.named()}.` : 'Nothing to save: nothing has changed.');
  }
}
