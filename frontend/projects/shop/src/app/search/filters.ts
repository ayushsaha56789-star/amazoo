import { Component, computed, input, output, signal } from '@angular/core';
import { type Filter, Icon, type Option } from 'ui';

import type { Sort } from './asked';
import { Panel } from './panel';
import { T } from '../words/t';

/** The button that opens the panel with everything that can be picked (panel.ts). */
@Component({
  selector: 'shop-filters',
  imports: [Icon, Panel, T],
  template: `
    <button class="btn s" type="button" aria-haspopup="dialog" [disabled]="!filters().length" (click)="shown.set(true)">
      <ui-icon name="filter" />{{ 'Filter and sort' | t }}
      @if (on(); as n) {
        <span class="n">{{ n }}<span class="unseen"> {{ 'picked' | t }}</span></span>
      }
    </button>
    <!-- the panel comes after the first page: while the shop is idle, or at once when the button is pressed -->
    @defer (when shown(); prefetch on idle) {
      <shop-filter-panel
        [shown]="shown()"
        (closed)="shown.set(false)"
        [filters]="filters()"
        [sort]="sort()"
        [total]="total()"
        [on]="on()"
        (pick)="pick.emit($event)"
        (order)="order.emit($event)"
        (clear)="clear.emit()"
      />
    }
  `,
  styles: `
    .btn .n {
      margin-right: -4px;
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

  /** Whether the panel is open. */
  protected readonly shown = signal(false);
  protected readonly on = computed(() => this.filters().flatMap((f) => f.options).filter((o) => o.on).length);
}
