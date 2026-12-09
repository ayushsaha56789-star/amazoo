import { afterNextRender, Component, computed, inject, Injector, input, linkedSignal, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { ProductForm, VariantRow, VariantText } from 'ui';
import { Messages } from 'ui';

import { Cell } from '../catalogue/fields';
import { mistake, money, readRupees } from '../catalogue/words';
import { FormState } from '../core/forms';
import { PANEL } from '../core/panel';
import { Server } from '../core/server';
import { priceText, sizeName } from '../stock/stock-line';

/** One line of the list while it is being changed. The key stays the same while the line moves. */
interface Line {
  key: number;
  /** 0 for a line that is not saved yet. */
  id: number;
  colour: string;
  /** Empty: no colour dot. */
  colourHex: string;
  size: string;
  sku: string;
  mrp: string;
  /** As saved: the price and stock are changed on the stock page. */
  saved?: VariantRow;
}

type Part = 'colour' | 'colourHex' | 'size' | 'sku' | 'mrp';

const MOST = 100;
const GREY = '#808080';
let made = 0;

const lineOf = (v: VariantRow, key = ++made): Line => ({
  key,
  id: v.id,
  colour: v.colour,
  colourHex: v.colourHex,
  size: v.size,
  sku: v.sku,
  mrp: priceText(v.mrp),
  saved: v,
});

const alike = (l: Line, v: VariantRow | undefined): boolean =>
  !!v &&
  l.id === v.id &&
  l.colour === v.colour &&
  l.colourHex === v.colourHex &&
  l.size === v.size &&
  l.sku === v.sku &&
  l.mrp === priceText(v.mrp);

/** The colour a name such as "Navy" or "Sea green" stands for, as the browser knows it; grey when it knows none. */
function colourFor(name: string): string {
  const paint = document.createElement('canvas').getContext('2d');
  if (!paint) return GREY;
  const words = name.toLowerCase().split(/\s+/).filter(Boolean);
  for (const guess of [words.join(''), ...words]) {
    paint.fillStyle = GREY;
    paint.fillStyle = guess;
    const found = String(paint.fillStyle);
    if (/^#[0-9a-f]{6}$/.test(found) && (found !== GREY || guess === 'grey' || guess === 'gray')) return found;
  }
  return GREY;
}

/**
 * The sizes and colours of a product, each with its own SKU and MRP. Lines are added, changed, moved and removed here,
 * and saved together; their price and stock are changed on the stock page.
 */
@Component({
  selector: 'admin-product-variants',
  imports: [Cell, RouterLink],
  template: `
    <form class="form" novalidate (submit)="save($event)">
      <fieldset class="form" [disabled]="!mayChange()">
        <p class="hint">
          Each size or colour gets its own line, with its own SKU, the code on its label. A product that comes in one
          size has one line. The price and the stock are changed on the page
          <a class="lk" [routerLink]="panel.stock" [queryParams]="{ q: name() }">Stock and prices</a>.
        </p>
        @if (lines().length) {
          <ol class="lines" aria-label="Sizes and colours">
            @for (l of lines(); track l.key; let i = $index, first = $first, last = $last) {
              <li class="panel">
                <fieldset class="line">
                  <legend class="h">{{ title(l) }}</legend>
                  <div class="cells">
                    <admin-cell
                      label="Colour"
                      [name]="at(i, 'colour')"
                      hint="Empty when there is one colour"
                      [value]="l.colour"
                      [maxlength]="40"
                      [first]="l.key === fresh"
                      [error]="form.at(at(i, 'colour'))"
                      (input)="edit(l, 'colour', $event)"
                    />
                    <admin-cell
                      label="Size"
                      [name]="at(i, 'size')"
                      hint="Empty when there is one size"
                      [value]="l.size"
                      [maxlength]="20"
                      [error]="form.at(at(i, 'size'))"
                      (input)="edit(l, 'size', $event)"
                    />
                    <admin-cell
                      label="SKU"
                      [name]="at(i, 'sku')"
                      [value]="l.sku"
                      [maxlength]="40"
                      [plain]="true"
                      [error]="form.at(at(i, 'sku'))"
                      (input)="edit(l, 'sku', $event)"
                    />
                    <admin-cell
                      label="MRP in rupees"
                      [name]="at(i, 'mrp')"
                      inputmode="decimal"
                      [value]="l.mrp"
                      [maxlength]="12"
                      [error]="form.at(at(i, 'mrp'))"
                      (input)="edit(l, 'mrp', $event)"
                    />
                  </div>
                  <div class="row dot">
                    <label class="tick">
                      <input type="checkbox" [checked]="!!l.colourHex" (change)="showDot(l, $event)" />
                      Show a colour dot
                    </label>
                    @if (l.colourHex) {
                      <input
                        class="swatch"
                        type="color"
                        [value]="l.colourHex"
                        [attr.aria-label]="'Colour of the dot for ' + title(l)"
                        (input)="edit(l, 'colourHex', $event)"
                      />
                    }
                    <input type="hidden" [name]="at(i, 'colourHex')" [value]="l.colourHex" />
                    @if (form.at(at(i, 'colourHex')); as said) {
                      <span class="err">{{ said }}</span>
                    }
                  </div>
                  <p class="m">{{ stock(l) }}</p>
                  <div class="row">
                    <button
                      class="btn s"
                      type="button"
                      [id]="'v-up-' + l.key"
                      [disabled]="first"
                      [attr.aria-label]="'Move ' + title(l) + ' up'"
                      (click)="move(l, -1)"
                    >
                      Up
                    </button>
                    <button
                      class="btn s"
                      type="button"
                      [id]="'v-down-' + l.key"
                      [disabled]="last"
                      [attr.aria-label]="'Move ' + title(l) + ' down'"
                      (click)="move(l, 1)"
                    >
                      Down
                    </button>
                    <button
                      class="btn s"
                      type="button"
                      [id]="'v-remove-' + l.key"
                      [attr.aria-label]="'Remove ' + title(l)"
                      (click)="remove(l)"
                    >
                      Remove
                    </button>
                  </div>
                </fieldset>
              </li>
            }
          </ol>
        } @else {
          <p class="m">No sizes or colours yet.</p>
        }
        @if (mayChange()) {
          <div>
            <button class="btn" type="button" id="v-add" [disabled]="lines().length >= most" (click)="add()">
              Add a size or colour
            </button>
          </div>
        }
        @if (form.general(); as said) {
          <p class="err" role="alert">{{ said }}</p>
        }
        @if (mayChange()) {
          <div class="row">
            <button class="btn p" [disabled]="form.busy()">Save the sizes and colours</button>
            @if (changed()) {
              <button class="btn" type="button" (click)="undo()">Cancel the changes</button>
            }
          </div>
        }
      </fieldset>
    </form>
  `,
  styles: `
    .lines {
      display: grid;
      gap: 8px;
      padding: 0;
      list-style: none;
    }
    .line {
      display: grid;
      gap: 12px;
    }
    .cells {
      display: grid;
      gap: 12px 16px;
    }
    @media (min-width: 640px) {
      .cells {
        grid-template-columns: 1fr 1fr;
      }
    }
    @media (min-width: 1100px) {
      .cells {
        grid-template-columns: repeat(4, minmax(0, 1fr));
      }
    }
    .dot {
      align-items: center;
      min-height: var(--tap);
    }
    .swatch {
      width: var(--tap);
      height: var(--tap);
      padding: 2px;
      border: 1px solid var(--line);
      border-radius: var(--radius);
      background: var(--s1);
      cursor: pointer;
    }
  `,
})
export class ProductVariants {
  readonly product = input.required<ProductForm>();
  readonly mayChange = input(true);
  readonly saved = output<ProductForm>();

  private readonly server = inject(Server);
  protected readonly panel = inject(PANEL);
  private readonly messages = inject(Messages);
  private readonly injector = inject(Injector);

  protected readonly form = new FormState();
  protected readonly most = MOST;
  /** The key of the line just added, whose first field takes the focus. */
  protected fresh = 0;

  private readonly variants = computed(() => this.product().variants);
  protected readonly name = computed(() => this.product().text.name);
  /** After saving, lines keep their keys, so nothing on the page jumps. */
  protected readonly lines = linkedSignal<readonly VariantRow[], Line[]>({
    source: this.variants,
    computation: (rows, before) =>
      rows.map((v) => {
        const same = before?.value.find((l) =>
          l.id
            ? l.id === v.id
            : l.colour.trim().toLowerCase() === v.colour.toLowerCase() &&
              l.size.trim().toLowerCase() === v.size.toLowerCase(),
        );
        return lineOf(v, same?.key);
      }),
  });
  protected readonly changed = computed(() => {
    const now = this.lines();
    const was = this.variants();
    return now.length !== was.length || now.some((l, i) => !alike(l, was[i]));
  });

  protected at(i: number, part: Part): string {
    return `variants[${i}].${part}`;
  }

  protected title(l: Line): string {
    return l.colour.trim() || l.size.trim() ? sizeName(l.colour.trim(), l.size.trim()) : l.id ? 'One size' : 'New line';
  }

  protected stock(l: Line): string {
    const v = l.saved;
    if (!v) return 'New: once saved, give it a price and a stock on the page Stock and prices.';
    const price = v.price === undefined ? 'No price yet' : `Price ${money(v.price)}`;
    return `${price}. ${v.left.toLocaleString('en-IN')} in stock.`;
  }

  protected edit(l: Line, part: Part, event: Event): void {
    const value = (event.target as HTMLInputElement).value;
    this.lines.update((all) => all.map((x) => (x.key === l.key ? { ...x, [part]: value } : x)));
  }

  protected showDot(l: Line, event: Event): void {
    const on = (event.target as HTMLInputElement).checked;
    const hex = on ? (l.saved?.colourHex || colourFor(l.colour)) : '';
    this.lines.update((all) => all.map((x) => (x.key === l.key ? { ...x, colourHex: hex } : x)));
  }

  protected add(): void {
    const key = ++made;
    this.fresh = key;
    this.lines.update((all) => [...all, { key, id: 0, colour: '', colourHex: '', size: '', sku: '', mrp: '' }]);
  }

  protected move(l: Line, by: -1 | 1): void {
    this.lines.update((all) => {
      const i = all.findIndex((x) => x.key === l.key);
      const j = i + by;
      if (i < 0 || j < 0 || j >= all.length) return all;
      const next = [...all];
      [next[i], next[j]] = [next[j], next[i]];
      return next;
    });
    const [there, other] = by < 0 ? ['up', 'down'] : ['down', 'up'];
    this.focus(`v-${there}-${l.key}`, `v-${other}-${l.key}`);
  }

  protected remove(l: Line): void {
    const all = this.lines();
    const i = all.findIndex((x) => x.key === l.key);
    const next = all[i + 1] ?? all[i - 1];
    this.lines.set(all.filter((x) => x.key !== l.key));
    this.messages.say(`${this.title(l)} is off the list. Save the sizes and colours to make it final.`);
    this.focus(next ? `v-remove-${next.key}` : 'v-add');
  }

  protected undo(): void {
    this.form.clear();
    this.lines.set(this.variants().map((v) => lineOf(v)));
    this.messages.say('The sizes and colours are as they were.');
  }

  protected async save(event: Event): Promise<void> {
    if (!this.changed()) {
      event.preventDefault();
      this.messages.say('Nothing to save: nothing has changed.');
      return;
    }
    let answer: ProductForm | undefined;
    const done = await this.form.send(event, async () => {
      const variants: VariantText[] = this.lines().map((l, i) => {
        const mrp = readRupees(l.mrp);
        if (Number.isNaN(mrp)) {
          throw mistake(this.at(i, 'mrp'), 'Please write the MRP in rupees, such as 1299 or 1299.50.');
        }
        return {
          id: l.id,
          sku: l.sku.trim(),
          colour: l.colour.trim().replace(/\s+/g, ' '),
          colourHex: l.colourHex,
          size: l.size.trim().replace(/\s+/g, ' '),
          mrp: mrp ?? undefined,
        };
      });
      answer = await this.server.send<ProductForm>('PUT', `${this.panel.api}/products/${this.product().id}/variants`, {
        variants,
      });
    });
    if (done && answer) {
      this.saved.emit(answer);
      this.messages.say('The sizes and colours are saved.');
    }
  }

  /** After the page is drawn again: the first of these that can take the focus. */
  private focus(...ids: string[]): void {
    afterNextRender(
      {
        write: () => {
          for (const id of ids) {
            const target = document.getElementById(id) as HTMLButtonElement | null;
            if (target && !target.disabled) {
              target.focus();
              return;
            }
          }
        },
      },
      { injector: this.injector },
    );
  }
}
