import { afterRenderEffect, Component, input, output, viewChild } from '@angular/core';
import { type Filter, type Option, Sheet } from 'ui';

import { type Sort, SORTS } from './asked';
import { T, Tx } from '../words/t';

/**
 * The panel with everything that can be picked; its button is in filters.ts. Each tap answers at once, on the page
 * behind it too. It has a file of its own, fetched while the shop is idle: nobody needs it before the button is
 * pressed, and the first page is lighter without it. It opens and closes the way the cart does (cart/drawer.ts).
 */
@Component({
  selector: 'shop-filter-panel',
  imports: [Sheet, T, Tx],
  template: `
    <ui-sheet #sheet [name]="'Filter and sort' | t" (closed)="closed.emit()">
      <fieldset>
        <legend class="l">{{ 'Sort by' | t }}</legend>
        <div class="chips">
          @for (s of sorts; track s.key) {
            <button class="chip" type="button" [attr.aria-pressed]="s.key === sort()" (click)="order.emit(s.key)">
              {{ s.label | tx }}
            </button>
          }
        </div>
      </fieldset>
      @for (f of filters(); track f.kind) {
        <fieldset>
          <legend class="l">{{ f.label | tx }}</legend>
          <div class="chips">
            @for (o of f.options; track o.key) {
              <button class="chip" type="button" [attr.aria-pressed]="o.on" (click)="pick.emit(o)">
                @if (o.hex) {
                  <i [style.background]="o.hex"></i>
                }
                {{ o.label | tx }}<span class="c" aria-hidden="true">{{ o.count }}</span>
                <span class="unseen">, {{ o.count === 1 ? ('1 product' | t) : ('{count} products' | t: { count: o.count }) }}</span>
              </button>
            }
          </div>
        </fieldset>
      }
      <div class="foot" foot>
        <button class="btn" type="button" [disabled]="!on() && sort() === 'match'" (click)="clear.emit()">
          {{ 'Clear' | t }}
        </button>
        <button class="btn p" type="button" (click)="sheet.close()">
          {{ total() ? (total() === 1 ? ('Show 1 product' | t) : ('Show {count} products' | t: { count: total() })) : ('Close' | t) }}
        </button>
      </div>
    </ui-sheet>
  `,
  styles: `
    fieldset {
      padding-block: 20px;
      display: grid;
      gap: 12px;
    }
    fieldset + fieldset {
      border-top: 1px solid var(--line);
    }
    /* only a floating legend takes part in the grid */
    legend {
      float: left;
      padding: 0;
    }
    .chip i {
      width: 18px;
      height: 18px;
      border-radius: 50%;
      box-shadow: inset 0 0 0 1px #0003;
    }
    .chip[aria-pressed='true'] i {
      box-shadow: 0 0 0 2px var(--on);
    }
    .c {
      color: var(--mut);
      font-weight: 400;
      font-variant-numeric: tabular-nums;
    }
    .chip[aria-pressed='true'] .c {
      color: inherit;
    }
    .foot {
      display: flex;
      gap: 12px;
    }
    .foot .p {
      flex: 1;
      font-variant-numeric: tabular-nums;
    }
  `,
})
export class Panel {
  /** Open or not: the button opens it. */
  readonly shown = input.required<boolean>();
  /** It closed, whichever way: "Show … products", Escape, "Back", the close button or a tap beside it. */
  readonly closed = output<void>();
  readonly filters = input.required<Filter[]>();
  readonly sort = input.required<Sort>();
  readonly total = input.required<number>();
  /** How many are picked. */
  readonly on = input.required<number>();
  readonly pick = output<Option>();
  readonly order = output<Sort>();
  readonly clear = output<void>();

  protected readonly sorts = Object.entries(SORTS).map(([key, label]) => ({ key: key as Sort, label }));
  private readonly sheet = viewChild.required(Sheet);

  constructor() {
    afterRenderEffect(() => (this.shown() ? this.sheet().open() : this.sheet().close()));
  }
}
