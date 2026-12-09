import { Component, computed, inject, input, linkedSignal, resource } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { SellerOrderList } from 'ui';

import { pageNumber } from '../catalogue/query';
import { count } from '../catalogue/words';
import { Server, why } from '../core/server';
import { when } from '../core/time';
import { STEP_NAMES } from '../orders/steps';

/** A day from the server, such as 2026-12-15, as "15 Dec 2026". */
const DAY = new Intl.DateTimeFormat('en-IN', { dateStyle: 'medium', timeZone: 'UTC' });

/**
 * The orders that hold a seller's things, newest first: how far each one is and the seller's things in it, with
 * nothing of who placed it. Sending the parcels stays the shop's work for now.
 */
@Component({
  selector: 'admin-seller-orders-page',
  imports: [RouterLink],
  template: `
    <div class="in page">
      <h1 class="d">Your orders</h1>
      <p class="m">
        The orders that hold your things, newest first, with only your things in them. The shop packs and sends the
        parcels for now, and keeps the shoppers' names and addresses to itself.
      </p>

      @if (list.error()) {
        <p class="err" role="alert">{{ trouble() }}</p>
        <div><button class="btn p" type="button" (click)="list.reload()">Try again</button></div>
      }
      @if (shown(); as l) {
        <p class="m" role="status">{{ said() }}</p>
        @if (l.rows.length) {
          <ul class="orders" [class.old]="list.isLoading()" aria-label="Orders">
            @for (o of l.rows; track o.number) {
              <li class="panel">
                <div class="top">
                  <span class="number">{{ o.number }}</span>
                  <span class="step">{{ step(o.status) }}</span>
                  <span class="m">Confirmed {{ when(o.confirmedAt) }}</span>
                  <span class="m">Promised to arrive by {{ day(o.arrivesOn) }}</span>
                </div>
                <ul class="things" [attr.aria-label]="'Your things in order ' + o.number">
                  @for (t of o.lines; track t.sku) {
                    <li>
                      <span class="name">
                        {{ t.name }}
                        @if (kind(t.colour, t.size); as k) {
                          <span class="m">{{ k }}</span>
                        }
                      </span>
                      <span class="m">SKU {{ t.sku }}</span>
                      <span>{{ t.quantity }} × {{ t.each }} = {{ t.sum }}</span>
                    </li>
                  }
                </ul>
                <p class="sum">Your things in this order come to {{ o.sum }}.</p>
              </li>
            }
          </ul>
        }
        @if (l.pages > 1) {
          <nav class="pages" aria-label="Pages">
            @if (l.page > 1) {
              <a class="btn s" [routerLink]="[]" [queryParams]="{ page: l.page - 1 }">Previous page</a>
            }
            <span>Page {{ l.page }} of {{ l.pages }}</span>
            @if (l.page < l.pages) {
              <a class="btn s" [routerLink]="[]" [queryParams]="{ page: l.page + 1 }">Next page</a>
            }
          </nav>
        }
      } @else if (!list.error()) {
        <p class="m" role="status">Asking the server.</p>
      }
    </div>
  `,
  styles: `
    .orders {
      display: grid;
      gap: 8px;
      padding: 0;
      list-style: none;
      transition: opacity var(--t-fade) var(--ease);
    }
    .old {
      opacity: 0.6;
    }
    .top {
      display: flex;
      flex-wrap: wrap;
      align-items: baseline;
      gap: 4px 16px;
    }
    .number {
      font-variant-numeric: tabular-nums;
      font-weight: 600;
    }
    .step {
      font-weight: 600;
    }
    .things {
      display: grid;
      gap: 4px;
      margin: 8px 0 0;
      padding: 0;
      list-style: none;
    }
    .things li {
      display: flex;
      flex-wrap: wrap;
      gap: 4px 16px;
    }
    .name {
      flex: 1 1 16rem;
      min-width: 0;
      overflow-wrap: anywhere;
    }
    .name .m {
      margin-left: 8px;
    }
    .sum {
      margin: 8px 0 0;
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
export class SellerOrdersPage {
  /** From the address: /seller/orders?page=2 */
  readonly page = input<string>();

  private readonly server = inject(Server);

  protected readonly list = resource({
    params: () => ({ page: pageNumber(this.page()) }),
    loader: ({ params }) => this.server.get<SellerOrderList>(`/api/seller/orders?page=${params.page}`),
  });
  /** The last answer stays on the page while the next one comes. */
  protected readonly shown = linkedSignal<SellerOrderList | undefined, SellerOrderList | undefined>({
    source: () => (this.list.hasValue() ? this.list.value() : undefined),
    computation: (now, before) => now ?? before?.value,
  });
  protected readonly trouble = computed(() => why(this.list.error()));
  protected readonly said = computed(() => {
    const l = this.shown();
    if (!l) return '';
    return l.total ? `${count(l.total, 'order')}.` : 'No orders with your things yet.';
  });

  protected readonly when = when;

  protected step(status: string): string {
    return STEP_NAMES[status] ?? status;
  }

  protected day(iso: string): string {
    return DAY.format(new Date(`${iso}T00:00:00Z`));
  }

  /** "Red, size M", or nothing when the product comes in one kind only. */
  protected kind(colour: string, size: string): string {
    return [colour, size ? `size ${size}` : ''].filter(Boolean).join(', ');
  }
}
