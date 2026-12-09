import { Component, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { SellerAccount } from 'ui';

import { Server, why } from '../core/server';
import { when } from '../core/time';

/**
 * The one page of a seller: how their seller account stands, and the details the shop has of them. The bank account
 * shows only its last 4 digits. To change a detail, the seller asks the shop; their password and their phone are on
 * their account page.
 */
@Component({
  selector: 'admin-seller-page',
  imports: [RouterLink],
  template: `
    <div class="in page">
      <h1 class="d">Your seller account</h1>
      @if (trouble(); as said) {
        <p class="err" role="alert">{{ said }}</p>
      } @else if (me(); as s) {
        <p class="state">
          @if (s.status === 'APPROVED') {
            You sell as <strong>{{ s.shownName }}</strong>{{ s.approvedAt ? ', since ' + when(s.approvedAt) : '' }}.
          } @else {
            Your seller account is stopped.
          }
        </p>
        @if (s.status === 'APPROVED') {
          <p>
            Add your products, with their sizes, photos and videos, and set their prices and stock:
            <a class="lk" routerLink="/seller/products">Your products</a>,
            <a class="lk" routerLink="/seller/stock">Stock and prices</a>.
          </p>
          <p>See the orders that hold your things: <a class="lk" routerLink="/seller/orders">Your orders</a>.</p>
        }
        <section class="panel" aria-labelledby="details-title">
          <h2 class="h" id="details-title">What the shop has of you</h2>
          <dl class="facts">
            <dt>Name shoppers see</dt>
            <dd>{{ s.shownName }}</dd>
            <dt>Name of the business</dt>
            <dd>{{ s.businessName }}</dd>
            <dt>Who we talk to</dt>
            <dd>{{ s.contactName }}</dd>
            <dt>Mobile number</dt>
            <dd>{{ s.mobile }}</dd>
            <dt>E-mail address</dt>
            <dd>{{ s.email }}</dd>
            <dt>PAN</dt>
            <dd class="code">{{ s.pan }}</dd>
            <dt>GSTIN</dt>
            <dd class="code">{{ s.gstin }}</dd>
            <dt>Pickup address</dt>
            <dd>{{ s.address }}, {{ s.town }}, {{ s.state }} {{ s.pin }}</dd>
            <dt>Bank account</dt>
            <dd>{{ s.holder }}, the number ending in {{ s.bankLast4 }}, IFSC <span class="code">{{ s.ifsc }}</span></dd>
            <dt>Applied</dt>
            <dd>{{ when(s.appliedAt) }}</dd>
          </dl>
          <p class="m">
            To change one of these, please tell the shop. Your password and your phone for the codes are on
            <a class="lk" routerLink="/account">your account page</a>.
          </p>
        </section>
      } @else {
        <p class="m" role="status">Asking the server.</p>
      }
    </div>
  `,
  styles: `
    .state,
    .panel {
      max-width: 720px;
    }
    .panel {
      display: grid;
      gap: 12px;
    }
    h2,
    p {
      margin: 0;
    }
    .facts {
      display: grid;
      grid-template-columns: minmax(120px, max-content) 1fr;
      gap: 4px 16px;
      margin: 0;
    }
    .facts dt {
      color: var(--mut);
    }
    .facts dd {
      margin: 0;
      overflow-wrap: anywhere;
    }
    .code {
      letter-spacing: 0.04em;
    }
  `,
})
export class SellerPage {
  private readonly server = inject(Server);

  protected readonly me = signal<SellerAccount | null>(null);
  protected readonly trouble = signal('');
  protected readonly when = when;

  constructor() {
    this.server
      .get<SellerAccount>('/api/seller/me')
      .then((me) => this.me.set(me))
      .catch((e: unknown) => this.trouble.set(why(e)));
  }
}
