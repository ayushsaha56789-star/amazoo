import { Component, computed, inject, input, linkedSignal, resource } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { DepartmentRow, ProductList, ProductRow } from 'ui';
import { Photo } from 'ui';

import { pageNumber, Query } from '../catalogue/query';
import { count, listed, money, STATE_NAMES, stateName } from '../catalogue/words';
import { Server, why } from '../core/server';
import { mayHere, PANEL } from '../core/panel';

const STATES = [{ code: '', name: 'All' }, ...Object.entries(STATE_NAMES).map(([code, name]) => ({ code, name }))];

/** All products, to find one quickly: by words, by state, by department, or those running low. */
@Component({
  selector: 'admin-products-page',
  imports: [RouterLink, Photo],
  template: `
    <div class="in page">
      <div class="top">
        <h1 class="d">{{ panel.seller ? 'Your products' : 'Products' }}</h1>
        @if (mayAdd()) {
          <a class="btn p" [routerLink]="[panel.products, 'new']">Add a product</a>
        }
      </div>

      <form class="filters" role="search" novalidate (submit)="find($event)">
        <div class="field words">
          <label class="l" for="products-q">Find a product</label>
          <div class="row">
            <input
              id="products-q"
              class="field-in"
              name="q"
              type="search"
              autocomplete="off"
              placeholder="Name or SKU"
              [value]="q() ?? ''"
            />
            <button class="btn">Find</button>
          </div>
        </div>
        <div class="field">
          <label class="l" for="products-department">Department</label>
          <select
            #where
            id="products-department"
            class="field-in"
            name="department"
            (change)="pickDepartment(where)"
          >
            <option value="" [selected]="!department()">All departments</option>
            @for (d of departments.hasValue() ? departments.value() : []; track d.id) {
              <option [value]="d.id" [selected]="department() === '' + d.id">{{ d.name }}</option>
            }
          </select>
        </div>
        @if (sellers().length) {
          <div class="field">
            <label class="l" for="products-seller">Seller</label>
            <select #who id="products-seller" class="field-in" name="seller" (change)="pickSeller(who)">
              <option value="" [selected]="!seller()">All sellers</option>
              @for (s of sellers(); track s.id) {
                <option [value]="s.id" [selected]="seller() === '' + s.id">{{ s.name }}</option>
              }
            </select>
          </div>
        }
        <fieldset class="states">
          <legend class="l">State</legend>
          <div class="chips">
            @for (s of states; track s.code) {
              <button
                #chip
                class="chip"
                type="button"
                [attr.aria-pressed]="(state() ?? '') === s.code"
                (click)="pickState(s.code, chip)"
              >
                {{ s.name }}
              </button>
            }
          </div>
        </fieldset>
        <label class="tick">
          <input #low type="checkbox" [checked]="few() === 'true'" (change)="showFew(low)" />
          Only those running low or gone
        </label>
      </form>

      @if (list.error()) {
        <p class="err" role="alert">{{ trouble() }}</p>
        <div><button class="btn p" type="button" (click)="list.reload()">Try again</button></div>
      }
      @if (shown(); as l) {
        <p class="m" role="status">{{ said() }}</p>
        <ul class="rows" [class.old]="list.isLoading()" aria-label="Products">
          @for (p of l.rows; track p.id) {
            <li class="panel">
              @if (p.photo) {
                <ui-photo class="pic" [picture]="p.photo" sizes="72px" [quiet]="true" />
              } @else {
                <span class="pic none" aria-hidden="true"></span>
              }
              <div class="what">
                <a class="lk name" [routerLink]="[panel.products, p.id]">{{ p.name }}</a>
                <span class="m">{{ p.department }}{{ sellers().length ? ', sold by ' + p.seller : '' }}</span>
                <span class="facts-line">
                  <span [class.live]="p.state === 'live'">{{ stateName(p.state) }}</span>
                  <span>{{ sizes(p) }}</span>
                  @if (p.priceFrom !== undefined) {
                    <span>from {{ money(p.priceFrom) }}</span>
                  }
                  <span>{{ stock(p) }}</span>
                </span>
                @if (p.missing.length) {
                  <span class="m">Still needs {{ listed(p.missing) }}.</span>
                }
                @if (p.notOnSale) {
                  <span class="m">{{ p.notOnSale }}</span>
                }
              </div>
            </li>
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
    .top {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 8px 16px;
    }
    .filters {
      display: grid;
      gap: 8px 16px;
      grid-template-columns: 1fr;
    }
    .filters .row {
      flex-wrap: nowrap;
    }
    .filters input[type='search'] {
      flex: 1;
      min-width: 0;
    }
    @media (min-width: 760px) {
      .filters {
        grid-template-columns: minmax(0, 2fr) minmax(0, 1fr);
      }
      .states,
      .tick {
        grid-column: 1 / -1;
      }
    }
    .rows {
      display: grid;
      gap: 8px;
      padding: 0;
      list-style: none;
      transition: opacity var(--t-fade) var(--ease);
    }
    .old {
      opacity: 0.6;
    }
    .rows > li {
      display: flex;
      align-items: flex-start;
      gap: 16px;
    }
    .pic {
      flex: none;
      width: 72px;
      height: 72px;
    }
    .none {
      display: block;
      border: 1px dashed var(--bold);
      border-radius: var(--radius);
    }
    .what {
      display: grid;
      gap: 2px;
      min-width: 0;
    }
    .name {
      font-weight: 600;
    }
    .facts-line {
      display: flex;
      flex-wrap: wrap;
      gap: 0 12px;
    }
    .live {
      font-weight: 600;
    }
    .pages {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 8px 16px;
    }
  `,
})
export class ProductsPage {
  /** From the address: /products?q=shirt&state=live&department=3&seller=2&few=true&page=2 */
  readonly q = input<string>();
  readonly state = input<string>();
  readonly department = input<string>();
  readonly seller = input<string>();
  readonly few = input<string>();
  readonly page = input<string>();

  private readonly server = inject(Server);
  protected readonly panel = inject(PANEL);
  private readonly query = new Query();

  protected readonly states = STATES;
  protected readonly money = money;
  protected readonly listed = listed;
  protected readonly stateName = stateName;
  protected readonly mayAdd = mayHere('PRODUCTS');

  protected readonly departments = resource({
    loader: () => this.server.get<DepartmentRow[]>(`${this.panel.api}/departments`),
  });
  protected readonly list = resource({
    params: () => ({
      q: (this.q() ?? '').trim(),
      state: this.state() ?? '',
      department: this.department() ?? '',
      seller: this.seller() ?? '',
      few: this.few() === 'true',
      page: pageNumber(this.page()),
    }),
    loader: ({ params }) => {
      const ask = new URLSearchParams({ q: params.q, few: String(params.few), page: String(params.page) });
      if (params.state) ask.set('state', params.state);
      if (/^\d+$/.test(params.department)) ask.set('department', params.department);
      if (/^\d+$/.test(params.seller)) ask.set('seller', params.seller);
      return this.server.get<ProductList>(`${this.panel.api}/products?${ask}`);
    },
  });
  /** The last answer stays on the page while the next one comes. */
  protected readonly shown = linkedSignal<ProductList | undefined, ProductList | undefined>({
    source: () => (this.list.hasValue() ? this.list.value() : undefined),
    computation: (now, before) => now ?? before?.value,
  });
  /** The sellers to choose from, once there is another seller than the shop: none for a seller. */
  protected readonly sellers = computed(() => this.shown()?.sellers ?? []);
  protected readonly trouble = computed(() => why(this.list.error()));
  protected readonly said = computed(() => {
    const l = this.shown();
    if (!l) return '';
    if (l.total) return `${count(l.total, 'product')}.`;
    const filtered = this.q() || this.state() || this.department() || this.seller() || this.few();
    return filtered ? 'No product fits. Please try other words or fewer choices.' : 'There are no products yet.';
  });

  protected sizes(p: ProductRow): string {
    return p.sizes ? count(p.sizes, 'size or colour', 'sizes and colours') : 'No sizes yet';
  }

  protected stock(p: ProductRow): string {
    if (!p.sizes) return '';
    if (p.left === 0) return 'Gone';
    return `${p.left.toLocaleString('en-IN')} in stock${p.fewLeft ? ', running low' : ''}`;
  }

  protected find(event: Event): void {
    event.preventDefault();
    const words = (event.target as HTMLFormElement).elements.namedItem('q') as HTMLInputElement;
    void this.query.set({ q: words.value.trim() || null, page: null }, words);
  }

  protected pickDepartment(where: HTMLSelectElement): void {
    void this.query.set({ department: where.value || null, page: null }, where);
  }

  protected pickSeller(who: HTMLSelectElement): void {
    void this.query.set({ seller: who.value || null, page: null }, who);
  }

  protected pickState(code: string, chip: HTMLElement): void {
    void this.query.set({ state: code || null, page: null }, chip);
  }

  protected showFew(box: HTMLInputElement): void {
    void this.query.set({ few: box.checked ? 'true' : null, page: null }, box);
  }
}
