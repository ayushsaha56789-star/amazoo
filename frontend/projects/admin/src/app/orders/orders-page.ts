import { Component, computed, inject, input, linkedSignal, resource } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { DispatchList } from 'ui';

import { pageNumber, Query } from '../catalogue/query';
import { count } from '../catalogue/words';
import { Server, why } from '../core/server';
import { when } from '../core/time';
import { STEP_NAMES, STEPS } from './steps';

/** The orders, one step at a time: what waits longest comes first, so it is packed and sent first. */
@Component({
  selector: 'admin-orders-page',
  imports: [RouterLink],
  template: `
    <div class="in page">
      <h1 class="d">Orders</h1>

      <nav class="steps" aria-label="Steps">
        @for (s of steps; track s) {
          <a
            class="btn s"
            [class.p]="s === chosen()"
            [routerLink]="[]"
            [queryParams]="{ step: s.toLowerCase(), page: null }"
            queryParamsHandling="merge"
            [attr.aria-current]="s === chosen() ? 'page' : null"
          >
            {{ names[s] }} <span class="n">{{ counted(s) }}</span>
          </a>
        }
      </nav>

      <form class="find" role="search" novalidate (submit)="find($event)">
        <label class="l" for="orders-q">Find an order by number, phone, name, town or PIN code</label>
        <div class="row">
          <input id="orders-q" class="field-in" name="q" type="search" autocomplete="off" [value]="q() ?? ''" />
          <button class="btn">Find</button>
        </div>
      </form>

      @if (list.error()) {
        <p class="err" role="alert">{{ trouble() }}</p>
        <div><button class="btn p" type="button" (click)="list.reload()">Try again</button></div>
      }
      @if (shown(); as l) {
        <p class="m" role="status">{{ said() }}</p>
        <ul class="lines" [class.old]="list.isLoading()" aria-label="Orders">
          @for (r of l.rows; track r.number) {
            <li class="panel">
              <a class="lk number" [routerLink]="[r.number]">{{ r.number }}</a>
              <span>
                {{ r.name }}, {{ r.city }} {{ r.pin }}
                @if (r.refusals) {
                  <span class="flag">{{ r.refusals === 1 ? '1 parcel' : r.refusals + ' parcels' }} refused before</span>
                }
                @if (r.call) {
                  <span class="flag">Call before packing</span>
                }
              </span>
              <span class="m">
                {{ r.things === 1 ? '1 thing' : r.things + ' things' }} ·
                {{
                  r.status === 'RETURNING' || r.status === 'BACK'
                    ? 'not delivered'
                    : r.total + (r.paidOnline ? ' paid online' : ' in cash')
                }}
              </span>
              <span class="m small">Confirmed {{ when(r.confirmedAt) }}</span>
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
    .steps,
    .pages {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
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
    .lines {
      display: grid;
      gap: 8px;
      padding: 0;
      list-style: none;
      transition: opacity var(--t-fade) var(--ease);
    }
    .lines li {
      display: grid;
      grid-template-columns: 9rem 1fr auto auto;
      gap: 4px 16px;
      align-items: baseline;
    }
    .number {
      font-variant-numeric: tabular-nums;
      font-weight: 600;
    }
    .old {
      opacity: 0.6;
    }
    /* the next order of a mobile number whose parcels were refused at the door stands out */
    .flag {
      display: inline-block;
      margin-left: 6px;
      padding: 0 8px;
      border: 1px solid var(--pop);
      border-radius: var(--round);
      background: color-mix(in oklab, var(--pop) 14%, var(--s2));
      font-size: 14px;
      white-space: nowrap;
    }
    @media (max-width: 860px) {
      .lines li {
        grid-template-columns: 1fr;
      }
    }
  `,
})
export class OrdersPage {
  /** From the address: /orders?step=packed&q=asha&page=2. Without a step, those to pack. */
  readonly step = input<string>();
  readonly q = input<string>();
  readonly page = input<string>();

  private readonly server = inject(Server);
  private readonly query = new Query();

  protected readonly steps = STEPS;
  protected readonly names = STEP_NAMES;
  protected readonly when = when;

  protected readonly chosen = computed(() => {
    const s = (this.step() ?? '').toUpperCase();
    return (STEPS as readonly string[]).includes(s) ? s : 'CONFIRMED';
  });
  protected readonly list = resource({
    params: () => ({ step: this.chosen(), q: (this.q() ?? '').trim(), page: pageNumber(this.page()) }),
    loader: ({ params }) =>
      this.server.get<DispatchList>(
        `/api/admin/orders?${new URLSearchParams({ step: params.step, q: params.q, page: String(params.page) })}`,
      ),
  });
  protected readonly shown = linkedSignal<DispatchList | undefined, DispatchList | undefined>({
    source: () => (this.list.hasValue() ? this.list.value() : undefined),
    computation: (now, before) => now ?? before?.value,
  });
  protected readonly trouble = computed(() => why(this.list.error()));
  protected readonly said = computed(() => {
    const l = this.shown();
    if (!l) return '';
    if (!l.total) return (this.q() ?? '').trim() ? 'Nothing found. Please try other words.' : 'No orders here now.';
    return `${count(l.total, 'order', 'orders')}.`;
  });

  protected counted(step: string): number {
    return this.shown()?.counts.find((c) => c.step === step)?.count ?? 0;
  }

  protected find(event: Event): void {
    event.preventDefault();
    const words = (event.target as HTMLFormElement).elements.namedItem('q') as HTMLInputElement;
    void this.query.set({ q: words.value.trim() || null, page: null }, words);
  }
}
