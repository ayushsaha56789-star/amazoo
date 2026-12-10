import { Component, computed, inject, resource } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { PayoutRow } from 'ui';

import { money } from '../catalogue/words';
import { Server, why } from '../core/server';
import { when } from '../core/time';

/**
 * A seller's payouts, newest first: once the days to send a thing back are over, what they sold is theirs, less the
 * shop's commission and the taxes the law asks the shop to take. Each opens its statement.
 */
@Component({
  selector: 'admin-seller-payouts-page',
  imports: [RouterLink],
  template: `
    <div class="in page">
      <h1 class="d">Your payouts</h1>
      <p class="m intro">
        Once the days to send a thing back are over, what you sold is yours. The shop keeps its commission and the GST
        on it, takes the TCS and the TDS the law asks for, which count as paid by you, and pays the rest into your bank
        account. Each payout has a statement to print.
      </p>
      @if (list.error()) {
        <p class="err" role="alert">{{ trouble() }}</p>
        <div><button class="btn p" type="button" (click)="list.reload()">Try again</button></div>
      } @else if (list.hasValue()) {
        @if (list.value().length) {
          <ul class="rows" aria-label="Your payouts">
            @for (r of list.value(); track r.id) {
              <li class="panel">
                <a class="lk number" [routerLink]="['/seller/payouts', r.id]">{{ r.number }}</a>
                <span>{{ money(r.sales) }} sold</span>
                <span class="amount">{{ money(r.amount) }} to you</span>
                <span class="m">
                  {{ r.status === 'paid' ? 'Paid ' + when(r.paidAt ?? r.madeAt) : 'On its way since ' + when(r.madeAt) }}
                </span>
              </li>
            }
          </ul>
        } @else {
          <p class="m" role="status">No payout yet.</p>
        }
      } @else {
        <p class="m" role="status">Asking the server.</p>
      }
    </div>
  `,
  styles: `
    .intro {
      max-width: 720px;
    }
    .rows {
      display: grid;
      gap: 8px;
      padding: 0;
      list-style: none;
    }
    .rows li {
      display: flex;
      flex-wrap: wrap;
      align-items: baseline;
      gap: 4px 16px;
    }
    .number {
      font-variant-numeric: tabular-nums;
      font-weight: 600;
    }
    .amount {
      font-weight: 600;
    }
  `,
})
export class SellerPayoutsPage {
  private readonly server = inject(Server);

  protected readonly list = resource({
    loader: () => this.server.get<PayoutRow[]>('/api/seller/payouts'),
  });
  protected readonly trouble = computed(() => why(this.list.error()));

  protected readonly when = when;
  protected readonly money = money;
}
