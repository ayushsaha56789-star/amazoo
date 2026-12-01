import { Component, computed, input, output } from '@angular/core';
import { type Filter, Icon, type Option, Sheet } from 'ui';

import { type Sort, SORTS } from './asked';

/** The button and the panel with everything that can be picked. Each tap answers at once, on the page behind it too. */
@Component({
  selector: 'shop-filters',
  imports: [Icon, Sheet],
  template: `
    <button class="btn s" type="button" aria-haspopup="dialog" [disabled]="!filters().length" (click)="sheet.open()">
      <ui-icon name="filter" />Filter and sort
      @if (on(); as n) {
        <span class="n">{{ n }}<span class="unseen"> picked</span></span>
      }
    </button>
    <ui-sheet #sheet name="Filter and sort">
      @if (sheet.used()) {
        <fieldset>
          <legend class="l">Sort by</legend>
          <div class="chips">
            @for (s of sorts; track s.key) {
              <button class="chip" type="button" [attr.aria-pressed]="s.key === sort()" (click)="order.emit(s.key)">
                {{ s.label }}
              </button>
            }
          </div>
        </fieldset>
        @for (f of filters(); track f.kind) {
          <fieldset>
            <legend class="l">{{ f.label }}</legend>
            <div class="chips">
              @for (o of f.options; track o.key) {
                <button class="chip" type="button" [attr.aria-pressed]="o.on" (click)="pick.emit(o)">
                  @if (o.hex) {
                    <i [style.background]="o.hex"></i>
                  }
                  {{ o.label }}<span class="c" aria-hidden="true">{{ o.count }}</span>
                  <span class="unseen">, {{ o.count === 1 ? '1 product' : o.count + ' products' }}</span>
                </button>
              }
            </div>
          </fieldset>
        }
      }
      <div class="foot" foot>
        <button class="btn" type="button" [disabled]="!on() && sort() === 'match'" (click)="clear.emit()">
          Clear
        </button>
        <button class="btn p" type="button" (click)="sheet.close()">
          {{ total() ? (total() === 1 ? 'Show 1 product' : 'Show ' + total() + ' products') : 'Close' }}
        </button>
      </div>
    </ui-sheet>
  `,
  styles: `
    .btn .n {
      margin-right: -4px;
    }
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
export class Filters {
  readonly filters = input.required<Filter[]>();
  readonly sort = input.required<Sort>();
  readonly total = input.required<number>();
  readonly pick = output<Option>();
  readonly order = output<Sort>();
  readonly clear = output<void>();

  protected readonly sorts = Object.entries(SORTS).map(([key, label]) => ({ key: key as Sort, label }));
  protected readonly on = computed(() => this.filters().flatMap((f) => f.options).filter((o) => o.on).length);
}
