import { Component, computed, inject, input, resource, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { GoesWithList, GoesWithRow, ProductForm, ProductList, ProductRow } from 'ui';
import { Messages, Photo } from 'ui';

import { stateName } from '../catalogue/words';
import { Server, why } from '../core/server';
import { reordered, Shelf } from './shelf';

/** At most so many products found are shown at once. */
const FOUND = 10;

/**
 * Goes well with this: the other products the team chose to show first under this one in the shop, in their order.
 * The team finds them by their name, adds them, puts them in order and takes them away; the server keeps who did it
 * in the log.
 */
@Component({
  selector: 'admin-product-goes-with',
  imports: [Photo, RouterLink],
  template: `
    <p class="hint">
      Up to {{ most() }} other products that go well with this one, such as a backpack with shoes. In the shop they come
      first under this product, in this order, as “Goes well with this”. Shoppers see only those on sale and in stock.
    </p>
    @if (list.hasValue()) {
      @if (chosen().length) {
        <ol class="rows" aria-label="Goes well with this, in its order">
          @for (g of chosen(); track g.id; let first = $first, last = $last) {
            <li class="panel">
              @if (g.photo) {
                <ui-photo class="pic" [picture]="g.photo" sizes="56px" [quiet]="true" />
              } @else {
                <span class="pic none" aria-hidden="true"></span>
              }
              <div class="what">
                <a class="lk name" [routerLink]="['/products', g.id]">{{ g.name }}</a>
                <span class="m">{{ g.department }}</span>
                @if (g.state !== 'live') {
                  <span class="m off">{{ stateName(g.state) }}: shoppers see it here once it is on sale.</span>
                }
                @if (mayChange()) {
                  <div class="row">
                    <button
                      class="btn s"
                      type="button"
                      [id]="'gw-up-' + g.id"
                      [disabled]="first || shelf.busy()"
                      [attr.aria-label]="'Move “' + g.name + '” earlier'"
                      (click)="move(g, -1)"
                    >
                      Earlier
                    </button>
                    <button
                      class="btn s"
                      type="button"
                      [id]="'gw-down-' + g.id"
                      [disabled]="last || shelf.busy()"
                      [attr.aria-label]="'Move “' + g.name + '” later'"
                      (click)="move(g, 1)"
                    >
                      Later
                    </button>
                    <button
                      class="btn s"
                      type="button"
                      [id]="'gw-remove-' + g.id"
                      [disabled]="shelf.busy()"
                      [attr.aria-label]="'Take away “' + g.name + '”'"
                      (click)="remove(g)"
                    >
                      Take away
                    </button>
                  </div>
                }
                @if (shelf.problem(); as trouble) {
                  @if (trouble.id === g.id) {
                    <p class="err" role="alert">{{ trouble.text }}</p>
                  }
                }
              </div>
            </li>
          }
        </ol>
      } @else {
        <p class="m">
          Nothing chosen yet. Until then the shop shows what shoppers often bought with it, and more of its department.
        </p>
      }

      @if (mayChange()) {
        <div class="panel add">
          <h3 class="h">Add a product</h3>
          <form class="find" role="search" novalidate (submit)="find($event)">
            <label class="l" for="gw-q">Find a product by its name</label>
            <div class="row">
              <input id="gw-q" class="field-in" name="q" type="search" autocomplete="off" maxlength="100" />
              <button class="btn" [disabled]="searching()">Find</button>
            </div>
          </form>
          @if (full()) {
            <p class="m">The list is full. Take a product away to add another.</p>
          }
          @if (searchTrouble(); as said) {
            <p class="err" role="alert">{{ said }}</p>
          }
          <p class="m" role="status">{{ foundSaid() }}</p>
          @if (found().length) {
            <ul class="rows" aria-label="Products found">
              @for (r of found(); track r.id) {
                <li class="panel">
                  @if (r.photo) {
                    <ui-photo class="pic" [picture]="r.photo" sizes="56px" [quiet]="true" />
                  } @else {
                    <span class="pic none" aria-hidden="true"></span>
                  }
                  <div class="what">
                    <span class="name">{{ r.name }}</span>
                    <span class="m">{{ r.department }} · {{ stateName(r.state) }}</span>
                    <div class="row">
                      <button
                        class="btn s"
                        type="button"
                        [id]="'gw-add-' + r.id"
                        [disabled]="full() || shelf.busy()"
                        [attr.aria-label]="'Add “' + r.name + '”'"
                        (click)="add(r)"
                      >
                        Add
                      </button>
                    </div>
                    @if (shelf.problem(); as trouble) {
                      @if (trouble.id === r.id) {
                        <p class="err" role="alert">{{ trouble.text }}</p>
                      }
                    }
                  </div>
                </li>
              }
            </ul>
          }
        </div>
      }
    } @else if (list.error()) {
      <p class="err" role="alert">{{ trouble() }}</p>
      <div><button class="btn p" type="button" (click)="list.reload()">Try again</button></div>
    } @else {
      <p class="m" role="status">Asking the server.</p>
    }
  `,
  styles: `
    .rows {
      display: grid;
      gap: 8px;
      padding: 0;
      list-style: none;
    }
    .rows > li {
      display: flex;
      align-items: flex-start;
      gap: 12px;
    }
    .pic {
      flex: none;
      width: 56px;
      height: 56px;
    }
    .none {
      display: block;
      border: 1px dashed var(--bold);
      border-radius: var(--radius);
    }
    .what {
      display: grid;
      gap: 4px;
      min-width: 0;
    }
    .name {
      font-weight: 600;
      overflow-wrap: anywhere;
    }
    .add {
      display: grid;
      gap: 8px;
    }
    .find {
      display: grid;
      gap: 4px;
      max-width: 640px;
    }
    .find .row {
      flex-wrap: nowrap;
    }
    .find input {
      flex: 1;
      min-width: 0;
    }
  `,
})
export class ProductGoesWith {
  readonly product = input.required<ProductForm>();
  readonly mayChange = input(true);

  private readonly server = inject(Server);
  private readonly messages = inject(Messages);

  protected readonly stateName = stateName;
  protected readonly shelf = new Shelf();

  /** Only the number of the product: its other parts change without changing this list. */
  private readonly id = computed(() => this.product().id);
  private readonly path = computed(() => `/api/admin/products/${this.id()}/goes-with`);

  protected readonly list = resource({
    params: () => ({ path: this.path() }),
    loader: ({ params }) => this.server.get<GoesWithList>(params.path),
  });
  protected readonly trouble = computed(() => why(this.list.error()));
  protected readonly chosen = computed(() => (this.list.hasValue() ? this.list.value().rows : []));
  protected readonly most = computed(() => (this.list.hasValue() ? this.list.value().most : 8));
  protected readonly full = computed(() => this.chosen().length >= this.most());

  /** The last search: what was typed, and what the server found, or null before the first one. */
  private readonly search = signal<{ q: string; rows: ProductRow[]; total: number } | null>(null);
  protected readonly searching = signal(false);
  protected readonly searchTrouble = signal('');

  /** What can be added of what was found: not this product, nor one that is in the list already. */
  private readonly addable = computed(() => {
    const taken = new Set([this.id(), ...this.chosen().map((g) => g.id)]);
    return (this.search()?.rows ?? []).filter((r) => !taken.has(r.id));
  });
  protected readonly found = computed(() => this.addable().slice(0, FOUND));

  protected readonly foundSaid = computed(() => {
    const s = this.search();
    if (!s) return '';
    const n = this.found().length;
    const named = s.q ? ` with “${s.q}” in its name` : '';
    if (!s.rows.length) return `No product${named}.`;
    if (!n) return `Every product found${named} is this one or in the list already.`;
    const more = s.total > s.rows.length || this.addable().length > n;
    return `${n === 1 ? '1 product' : `${n} products`} to add${more ? ': type more of the name to find others' : ''}.`;
  });

  protected async find(event: Event): Promise<void> {
    event.preventDefault();
    const q = String(new FormData(event.target as HTMLFormElement).get('q') ?? '').trim();
    this.searching.set(true);
    this.searchTrouble.set('');
    try {
      const ask = new URLSearchParams({ q, page: '1' });
      const answer = await this.server.get<ProductList>(`/api/admin/products?${ask}`);
      this.search.set({ q, rows: answer.rows, total: answer.total });
    } catch (e) {
      this.searchTrouble.set(why(e));
    } finally {
      this.searching.set(false);
    }
  }

  protected async add(r: ProductRow): Promise<void> {
    const shown = this.found();
    const i = shown.findIndex((x) => x.id === r.id);
    const next = [shown[i + 1], shown[i - 1]].filter((x) => x !== undefined).map((x) => `gw-add-${x.id}`);
    const done = await this.save(r.id, [...this.ids(), r.id], ...next, 'gw-q');
    if (done) this.messages.say(`“${r.name}” is added.`);
  }

  protected async move(g: GoesWithRow, by: -1 | 1): Promise<void> {
    const [there, other] = by < 0 ? ['up', 'down'] : ['down', 'up'];
    await this.save(g.id, reordered(this.ids(), g.id, by), `gw-${there}-${g.id}`, `gw-${other}-${g.id}`);
  }

  protected async remove(g: GoesWithRow): Promise<void> {
    const all = this.chosen();
    const i = all.findIndex((x) => x.id === g.id);
    const next = [all[i + 1], all[i - 1]].filter((x) => x !== undefined).map((x) => `gw-remove-${x.id}`);
    const done = await this.save(
      g.id,
      this.ids().filter((id) => id !== g.id),
      ...next,
      'gw-q',
    );
    if (done) this.messages.say(`“${g.name}” is taken away.`);
  }

  private ids(): number[] {
    return this.chosen().map((g) => g.id);
  }

  /** The whole new list, in its order. */
  private save(id: number, ids: number[], ...then: string[]): Promise<boolean> {
    return this.shelf.run(
      id,
      async () => this.list.set(await this.server.send<GoesWithList>('PUT', this.path(), { ids })),
      ...then,
    );
  }
}
