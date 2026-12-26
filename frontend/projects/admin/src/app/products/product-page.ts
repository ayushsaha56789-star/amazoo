import { afterNextRender, Component, computed, effect, inject, Injector, input, resource, signal } from '@angular/core';
import { Title } from '@angular/platform-browser';
import { Router, RouterLink } from '@angular/router';
import type { DepartmentRow, ProductForm, ProductText, StateText } from 'ui';
import { Messages } from 'ui';

import { listed, stateName } from '../catalogue/words';
import { about, Refused, Server, why } from '../core/server';
import { mayHere, PANEL } from '../core/panel';
import { ProductDetails } from './product-details';
import { ProductGoesWith } from './product-goes-with';
import { ProductModel } from './product-model';
import { ProductPhotos } from './product-photos';
import { ProductVariants } from './product-variants';
import { ProductVideos } from './product-videos';

/** The parts of a product page, in their order, for the links at its top. */
const PARTS = [
  { id: 'details', name: 'Details' },
  { id: 'sizes', name: 'Sizes and colours' },
  { id: 'photos', name: 'Photos' },
  { id: 'videos', name: 'Videos' },
  { id: 'model', name: '3D model' },
  { id: 'goes-with', name: 'Goes well with this' },
] as const;

/**
 * One product with all its parts: its words, its sizes and colours, its photos, videos and 3D model, what goes well with
 * it, and whether it is on sale.
 * A new product starts with its words only: the other parts need it to be there first.
 */
@Component({
  selector: 'admin-product-page',
  imports: [RouterLink, ProductDetails, ProductVariants, ProductPhotos, ProductVideos, ProductModel, ProductGoesWith],
  template: `
    <div class="in page">
      <a class="lk back" [routerLink]="panel.products">{{ panel.seller ? 'Your products' : 'All products' }}</a>

      @if (isNew()) {
        <h1 class="d">New product</h1>
        @if (!mayChange()) {
          <p>Only people who work on products add them.</p>
        } @else if (fresh.error()) {
          <p class="err" role="alert">{{ freshTrouble() }}</p>
          @if (noDepartment() && !panel.seller) {
            <div><a class="btn p" routerLink="/departments">Go to the departments</a></div>
          } @else {
            <div><button class="btn p" type="button" (click)="fresh.reload()">Try again</button></div>
          }
        } @else if (departments.error()) {
          <p class="err" role="alert">{{ departmentsTrouble() }}</p>
          <div><button class="btn p" type="button" (click)="departments.reload()">Try again</button></div>
        } @else if (start(); as s) {
          <p class="hint">First its words. Once it is added, it gets sizes, photos and prices.</p>
          <admin-product-details [text]="s.text" [departments]="s.departments" (saved)="added($event)" />
        } @else {
          <p class="m" role="status">Asking the server.</p>
        }
      } @else if (loaded(); as p) {
        <h1 class="d">{{ p.text.name }}</h1>
        @if (!panel.seller) {
          <p class="m">Sold by {{ p.seller }}</p>
        }
        @if (!mayChange()) {
          <p class="m">You can look at this product. Only people who work on products change it.</p>
        }

        <section class="panel state" aria-labelledby="state-h">
          <h2 class="h" id="state-h" tabindex="-1">{{ stateName(p.state) }}</h2>
          <p>{{ readiness(p) }}</p>
          @if (p.notOnSale) {
            <p class="m">{{ p.notOnSale }}</p>
          }
          @if (mayPrice()) {
            @if (p.state === 'live') {
              <div>
                <button class="btn" type="button" [disabled]="busy()" (click)="putOn(p, 'stopped')">
                  Take it off sale
                </button>
              </div>
            } @else if (!p.missing.length) {
              <div>
                <button class="btn p" type="button" [disabled]="busy()" (click)="putOn(p, 'live')">
                  {{ p.state === 'stopped' ? 'Put it on sale again' : 'Put it on sale' }}
                </button>
              </div>
            }
          } @else {
            <p class="m">Only people who work on prices put a product on sale or take it off.</p>
          }
          @if (stateTrouble(); as said) {
            <p class="err" role="alert">{{ said }}</p>
          }
        </section>

        <nav aria-label="Parts of the product">
          <ul class="parts">
            @for (part of parts(); track part.id) {
              <li>
                <a class="lk" [href]="here() + '#' + part.id" (click)="jump($event, part.id)">{{ part.name }}</a>
              </li>
            }
          </ul>
        </nav>

        <section class="part" id="details" aria-labelledby="details-h">
          <h2 class="h" id="details-h" tabindex="-1">Details</h2>
          @if (departments.hasValue()) {
            <admin-product-details
              [text]="p.text"
              [departments]="departments.value()"
              [product]="p.id"
              [mayChange]="mayChange()"
              (saved)="detailsSaved($event)"
            />
          } @else if (departments.error()) {
            <p class="err" role="alert">{{ departmentsTrouble() }}</p>
            <div><button class="btn p" type="button" (click)="departments.reload()">Try again</button></div>
          } @else {
            <p class="m" role="status">Asking the server.</p>
          }
        </section>

        <section class="part" id="sizes" aria-labelledby="sizes-h">
          <h2 class="h" id="sizes-h" tabindex="-1">Sizes and colours</h2>
          <admin-product-variants [product]="p" [mayChange]="mayChange()" (saved)="product.set($event)" />
        </section>

        <section class="part" id="photos" aria-labelledby="photos-h">
          <h2 class="h" id="photos-h" tabindex="-1">Photos</h2>
          <admin-product-photos [product]="p" [mayChange]="mayChange()" (saved)="product.set($event)" />
        </section>

        <section class="part" id="videos" aria-labelledby="videos-h">
          <h2 class="h" id="videos-h" tabindex="-1">Videos</h2>
          <admin-product-videos [product]="p" [mayChange]="mayChange()" (saved)="product.set($event)" />
        </section>

        <section class="part" id="model" aria-labelledby="model-h">
          <h2 class="h" id="model-h" tabindex="-1">3D model</h2>
          <admin-product-model [product]="p" [mayChange]="mayChange()" (saved)="product.set($event)" />
        </section>

        @if (!panel.seller) {
          <section class="part" id="goes-with" aria-labelledby="goes-with-h">
            <h2 class="h" id="goes-with-h" tabindex="-1">Goes well with this</h2>
            <admin-product-goes-with [product]="p" [mayChange]="mayChange()" />
          </section>
        }
      } @else if (wrongAddress()) {
        <h1 class="d">Product</h1>
        <p class="err" role="alert">There is no such product.</p>
      } @else if (product.error()) {
        <h1 class="d">Product</h1>
        <p class="err" role="alert">{{ productTrouble() }}</p>
        @if (!gone()) {
          <div><button class="btn p" type="button" (click)="product.reload()">Try again</button></div>
        }
      } @else {
        <h1 class="d">Product</h1>
        <p class="m" role="status">Asking the server.</p>
      }
    </div>
  `,
  styles: `
    .back {
      justify-self: start;
    }
    .state {
      display: grid;
      gap: 8px;
    }
    .parts {
      display: flex;
      flex-wrap: wrap;
      gap: 4px 20px;
      padding: 0;
      list-style: none;
    }
    .parts .lk {
      display: inline-flex;
      align-items: center;
      min-height: var(--tap);
    }
    .part {
      display: grid;
      gap: 16px;
      scroll-margin-top: 16px;
    }
  `,
})
export class ProductPage {
  /** From the address: /products/12, or nothing for /products/new. */
  readonly id = input<string>();

  private readonly server = inject(Server);
  protected readonly panel = inject(PANEL);
  private readonly messages = inject(Messages);
  private readonly router = inject(Router);
  private readonly title = inject(Title);
  private readonly injector = inject(Injector);

  /** A seller's product has no "Goes well with this": that is the shop's work. */
  protected readonly parts = computed(() => PARTS.filter((p) => !this.panel.seller || p.id !== 'goes-with'));
  protected readonly stateName = stateName;
  protected readonly mayChange = mayHere('PRODUCTS');
  protected readonly mayPrice = mayHere('PRICES');
  protected readonly isNew = computed(() => this.id() === undefined);
  /** 0 when the address holds no number. */
  private readonly number = computed(() => {
    const id = this.id() ?? '';
    return /^\d{1,15}$/.test(id) ? Number(id) : 0;
  });
  protected readonly wrongAddress = computed(() => !this.isNew() && !this.number());
  protected readonly here = computed(() => `${this.panel.products}/${this.number()}`);

  protected readonly product = resource({
    params: () => (this.number() ? { id: this.number() } : undefined),
    loader: ({ params }) => this.server.get<ProductForm>(`${this.panel.api}/products/${params.id}`),
  });
  /** What the form of a new product starts with. */
  protected readonly fresh = resource({
    params: () => (this.isNew() && this.mayChange() ? {} : undefined),
    loader: () => this.server.get<ProductText>(`${this.panel.api}/products/new`),
  });
  protected readonly departments = resource({
    loader: () => this.server.get<DepartmentRow[]>(`${this.panel.api}/departments`),
  });

  protected readonly loaded = computed(() => (this.product.hasValue() ? this.product.value() : undefined));
  protected readonly start = computed(() =>
    this.fresh.hasValue() && this.departments.hasValue()
      ? { text: this.fresh.value(), departments: this.departments.value() }
      : undefined,
  );
  protected readonly productTrouble = computed(() => why(this.product.error()));
  protected readonly freshTrouble = computed(() => why(this.fresh.error()));
  protected readonly departmentsTrouble = computed(() => why(this.departments.error()));
  /** The product is not there: trying again does not help. */
  protected readonly gone = computed(() => {
    const e = this.product.error();
    return e instanceof Refused && e.status === 404;
  });
  /** A product needs a department, and there is none yet. */
  protected readonly noDepartment = computed(() => !!about(this.fresh.error(), 'department'));

  protected readonly busy = signal(false);
  protected readonly stateTrouble = signal('');

  constructor() {
    effect(() => {
      const p = this.loaded();
      if (p) this.title.setTitle(`${p.text.name} · Admin`);
    });
  }

  protected readiness(p: ProductForm): string {
    if (p.missing.length) return `Before it can be on sale, it needs ${listed(p.missing)}.`;
    if (p.state !== 'live') return 'It has everything it needs to go on sale.';
    return p.notOnSale ? 'It is put on sale, but shoppers cannot buy it now.' : 'Shoppers can find it and buy it.';
  }

  protected async added(answer: ProductForm): Promise<void> {
    await this.router.navigate([this.panel.products, answer.id], { replaceUrl: true });
    this.messages.say('The product is added. Now give it sizes and colours, photos and prices.');
  }

  protected detailsSaved(answer: ProductForm): void {
    this.product.set(answer);
    this.messages.say('The details are saved.');
  }

  protected async putOn(p: ProductForm, state: 'live' | 'stopped'): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.stateTrouble.set('');
    try {
      const body: StateText = { state };
      const answer = await this.server.send<ProductForm>('PUT', `${this.panel.api}/products/${p.id}/state`, body);
      this.product.set(answer);
      const name = `“${answer.text.name}”`;
      this.messages.say(answer.state === 'live' ? `${name} is on sale now.` : `${name} is off sale now.`);
      // the button is gone; the heading says the new state
      this.focus('state-h');
    } catch (e) {
      this.stateTrouble.set(why(e));
    } finally {
      this.busy.set(false);
    }
  }

  /**
   * The links to the parts move the focus to their heading without asking the router: a new address would move the
   * focus to the top of the page. A click with Ctrl or the middle button still opens the part in a new tab.
   */
  protected jump(event: MouseEvent, part: string): void {
    if (event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    document.getElementById(`${part}-h`)?.focus();
  }

  private focus(id: string): void {
    afterNextRender({ write: () => document.getElementById(id)?.focus() }, { injector: this.injector });
  }
}
