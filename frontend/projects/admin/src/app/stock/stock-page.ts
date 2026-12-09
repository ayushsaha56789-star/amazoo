import { Component, computed, inject, input, linkedSignal, resource } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { StockList } from 'ui';

import { pageNumber, Query } from '../catalogue/query';
import { count } from '../catalogue/words';
import { PANEL } from '../core/panel';
import { Server, why } from '../core/server';
import { StockLine } from './stock-line';

/** Every size and colour with its price and its stock, to change many of them quickly. */
@Component({
  selector: 'admin-stock-page',
  imports: [RouterLink, StockLine],
  template: `
    <div class="in page">
      <h1 class="d">Stock and prices</h1>

      <form class="find" role="search" novalidate (submit)="find($event)">
        <div class="field">
          <label class="l" for="stock-q">Find a product or a SKU</label>
          <div class="row">
            <input
              id="stock-q"
              class="field-in"
              name="q"
              type="search"
              autocomplete="off"
              [value]="q() ?? ''"
            />
            <button class="btn">Find</button>
          </div>
        </div>
        <label class="tick">
          <input #low type="checkbox" [checked]="onlyFew()" (change)="showFew(low)" />
          Only what is running low or gone
        </label>
      </form>

      @if (list.error()) {
        <p class="err" role="alert">{{ trouble() }}</p>
        <div><button class="btn p" type="button" (click)="list.reload()">Try again</button></div>
      }
      @if (shown(); as l) {
        <p class="m" role="status">{{ said() }}</p>
        <ul class="lines" [class.old]="list.isLoading()" aria-label="Sizes and colours">
          @for (r of l.rows; track r.variant) {
            <li class="panel" [adminStockLine]="r"></li>
          }
        </ul>
        @if (l.pages > 1) {
          <nav class="pages" aria-label="Pages">
            @if (l.page > 1) {
              <a class="btn s" [routerLink]="[]" [queryParams]="{ page: l.page - 1 }" queryParamsHandling="merge">
                Previous page
              </a>
            }
            <span>Page {{ l.page }} of {{ l.pages }}</span>
            @if (l.page < l.pages) {
              <a class="btn s" [routerLink]="[]" [queryParams]="{ page: l.page + 1 }" queryParamsHandling="merge">
                Next page
              </a>
            }
          </nav>
        }
      } @else if (!list.error()) {
        <p class="m" role="status">Asking the server.</p>
      }
    </div>
  `,
  styles: `
    .find {
      display: grid;
      gap: 4px;
      max-width: 640px;
    }
    .find .row {
      flex-wrap: nowrap;
    }
    .find input[type='search'] {
      flex: 1;
      min-width: 0;
    }
    .lines {
      display: grid;
      gap: 8px;
      padding: 0;
      list-style: none;
      transition: opacity var(--t-fade) var(--ease);
    }
    .old {
      opacity: 0.6;
    }
    .pages {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 8px 16px;
    }
  `,
})
export class StockPage {
  /** From the address: /stock?q=shirt&few=true&page=2 */
  readonly q = input<string>();
  readonly few = input<string>();
  readonly page = input<string>();

  private readonly server = inject(Server);
  private readonly panel = inject(PANEL);
  private readonly query = new Query();

  protected readonly onlyFew = computed(() => this.few() === 'true');
  protected readonly list = resource({
    params: () => ({ q: (this.q() ?? '').trim(), few: this.onlyFew(), page: pageNumber(this.page()) }),
    loader: ({ params }) =>
      this.server.get<StockList>(
        `${this.panel.api}/stock?${new URLSearchParams({ q: params.q, few: String(params.few), page: String(params.page) })}`,
      ),
  });
  /** The last answer stays on the page while the next one comes. */
  protected readonly shown = linkedSignal<StockList | undefined, StockList | undefined>({
    source: () => (this.list.hasValue() ? this.list.value() : undefined),
    computation: (now, before) => now ?? before?.value,
  });
  protected readonly trouble = computed(() => why(this.list.error()));
  protected readonly said = computed(() => {
    const l = this.shown();
    if (!l) return '';
    if (!l.total) {
      return this.onlyFew() ? 'Nothing is running low.' : 'Nothing found. Please try other words.';
    }
    const what = count(l.total, 'size or colour', 'sizes and colours');
    return this.onlyFew() ? `${what} running low or gone.` : `${what}.`;
  });

  protected find(event: Event): void {
    event.preventDefault();
    const words = (event.target as HTMLFormElement).elements.namedItem('q') as HTMLInputElement;
    void this.query.set({ q: words.value.trim() || null, page: null }, words);
  }

  protected showFew(box: HTMLInputElement): void {
    void this.query.set({ few: box.checked ? 'true' : null, page: null }, box);
  }
}
