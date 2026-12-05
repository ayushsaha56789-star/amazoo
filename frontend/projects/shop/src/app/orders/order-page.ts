import { isPlatformBrowser } from '@angular/common';
import { Component, computed, effect, inject, input, PLATFORM_ID, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Icon, isZero, type OrderLine, type OrderPage, Photo, Rupees, type Shopper } from 'ui';

import { Account } from '../core/account';
import { Refused } from '../core/api';
import { Orders } from '../core/orders';
import { SendBack } from './send-back';
import { arrives, counted, placedOn } from './when';

/**
 * One order, as a bill: what was ordered, each at the price it was ordered at, where it goes, and what is paid in cash
 * at the door. The amount is the one the cart and the checkout said. Only the browser asks: the page from the server
 * waits for it.
 */
@Component({
  selector: 'shop-order',
  imports: [RouterLink, Icon, Photo, Rupees, SendBack],
  template: `
    <div class="in page">
      <a class="lk back" routerLink="/orders"><ui-icon name="back" />Your orders</a>
      <h1 class="d" tabindex="-1">Order <span class="number">{{ number() }}</span></h1>
      @let o = order();
      @if (!o) {
        @if (missing()) {
          <div class="panel lone" animate.enter="rise">
            <p class="h">We cannot find this order.</p>
            @if (account.signedIn()) {
              <p class="m">It is not one of the orders of this account.</p>
            } @else {
              <p class="m">
                It may have been placed on another phone or computer. A browser also stops showing an order 30 days
                after it was delivered or cancelled.
                <a class="lk" routerLink="/account" [state]="{ then: '/orders/' + number() }">Sign in</a> with the
                number it was placed with to see it.
              </p>
            }
            <a class="btn p" routerLink="/orders">See your orders</a>
          </div>
        } @else if (failed(); as f) {
          <div class="panel lone" animate.enter="rise">
            <p class="err" role="status">{{ f }}</p>
            <button class="btn" type="button" (click)="load()">Try again</button>
          </div>
        } @else {
          <p class="m wait">One moment…</p>
        }
      } @else {
        @let t = o.total;
        @let a = o.address;
        <div class="grid">
          <div class="main">
            <section class="panel state" aria-labelledby="state" animate.enter="rise">
              <!-- back in the shop is, for the shopper, the same as on its way back -->
              @switch (o.status === 'BACK' ? 'RETURNING' : o.status) {
                @case ('CANCELLED') {
                  <h2 class="h" id="state">Cancelled</h2>
                  @if (o.cancelled?.by === 'SHOP') {
                    <p>We are sorry, we had to cancel this order. {{ o.cancelled?.reason }}</p>
                  } @else {
                    <p>You cancelled this order.</p>
                  }
                  <p class="m">There is nothing to pay.</p>
                }
                @case ('RETURNING') {
                  <h2 class="h" id="state">Not delivered</h2>
                  <p>{{ undelivered(o) }}</p>
                  <p class="m">It comes back to us, and there is nothing to pay.</p>
                }
                @case ('DELIVERED') {
                  <h2 class="h when" id="state"><ui-icon name="tick" /><span>Delivered</span></h2>
                  <p class="m">Placed {{ placedOn(o.placedAt) }}. Thank you for shopping with us!</p>
                }
                @case ('WAITING') {
                  <h2 class="h" id="state">Not placed yet</h2>
                  <p>It waits for the code we texted to <b>{{ o.phone }}</b>. Type the code at the checkout to place it.</p>
                  <a class="btn" routerLink="/checkout">Back to the checkout</a>
                }
                @case ('LAPSED') {
                  <h2 class="h" id="state">Not placed</h2>
                  <p>The code was not typed within 15 minutes, so this order was not placed. Nothing is paid.</p>
                  <a class="btn" routerLink="/cart">Go to your cart</a>
                }
                @default {
                  <h2 class="h when" id="state">
                    <ui-icon name="van" />
                    @if (o.status === 'OUT') {
                      <span>Out for delivery today</span>
                    } @else {
                      <span>{{ arrives(o.arrival.date) }} {{ o.arrival.label }}</span>
                    }
                  </h2>
                  <p class="m">Placed {{ placedOn(o.placedAt) }}. Pay {{ t.door | rupees }} in cash when the parcel comes.</p>
                }
              }
              @if (o.track.length) {
                <ol class="track" aria-label="Where your order is">
                  @for (s of o.track; track s.step) {
                    <li [class.done]="s.done">
                      <span class="dot" aria-hidden="true"></span>
                      <span>{{ STEPS[s.step] }}</span>
                      <span class="unseen">{{ s.done ? ', done' : ', still to come' }}</span>
                    </li>
                  }
                </ol>
              }
              @if (o.parcel; as p) {
                <p class="m">
                  With {{ p.courier }}, parcel number <b>{{ p.tracking }}</b>.
                  @if (p.link) {
                    <a class="lk" [href]="p.link" target="_blank" rel="noopener">Follow your parcel</a>
                  }
                </p>
              }
              @if (o.canCancel) {
                @if (asking()) {
                  <div class="ask" role="group" aria-label="Cancel this order?">
                    <p>Cancel this order? You pay nothing.</p>
                    <button class="btn" type="button" (click)="cancel()" [disabled]="busy()">Yes, cancel it</button>
                    <button class="btn p" type="button" (click)="asking.set(false)">No, keep it</button>
                  </div>
                } @else {
                  <button class="btn" type="button" (click)="asking.set(true)">Cancel order</button>
                }
              }
              @if (said(); as w) {
                <p class="err" role="status">{{ w }}</p>
              }
            </section>

            @if (o.returnBy || o.returning) {
              <shop-send-back [order]="o" (changed)="took($event)" />
            }

            <section class="panel" aria-labelledby="things" animate.enter="rise">
              <h2 class="h" id="things">What you ordered</h2>
              <ul class="lines">
                @for (l of o.lines; track $index) {
                  <li>
                    <a class="pic" tabindex="-1" aria-hidden="true" [routerLink]="['/p', l.slug]" [queryParams]="kind(l)">
                      @if (l.picture; as p) {
                        <ui-photo [picture]="p" sizes="64px" [quiet]="true" />
                      }
                    </a>
                    <a class="what" [routerLink]="['/p', l.slug]" [queryParams]="kind(l)">
                      <span class="t">{{ l.name }}<span class="unseen">,</span></span>
                      <span class="m small">{{ l.colour }}@if (l.size) {<!---->, size {{ l.size }}}</span>
                    </a>
                    <span class="end">
                      <b class="money">{{ l.sum | rupees }}</b>
                      <span class="m small money">{{ l.quantity }} × {{ l.each | rupees }}</span>
                    </span>
                  </li>
                }
              </ul>
            </section>

            <section class="panel" aria-labelledby="where" animate.enter="rise">
              <h2 class="h" id="where">Where it goes</h2>
              <address>
                {{ a.name }}<br />
                {{ a.house }}<br />
                @if (a.area.trim()) {
                  {{ a.area }}<br />
                }
                {{ a.city }}, {{ a.state }} {{ a.pin }}
              </address>
              <p class="m small">Mobile number {{ o.phone }}</p>
            </section>
          </div>

          <aside class="panel sum" aria-labelledby="pay" animate.enter="rise">
            <h2 class="h" id="pay">Payment</h2>
            <dl>
              <div>
                <dt>Items ({{ count() }})</dt>
                <dd>{{ t.items | rupees }}</dd>
              </div>
              <div>
                <dt>Delivery</dt>
                <dd>{{ isZero(t.delivery) ? 'Free' : (t.delivery | rupees) }}</dd>
              </div>
              <div class="door">
                @if (o.status === 'CANCELLED' || o.status === 'RETURNING' || o.status === 'BACK') {
                  <dt>To pay</dt>
                  <dd>Nothing</dd>
                } @else if (o.status === 'DELIVERED') {
                  <dt>Paid in cash</dt>
                  <dd>{{ t.door | rupees }}</dd>
                } @else {
                  <dt>To pay in cash</dt>
                  <dd>{{ t.door | rupees }}</dd>
                }
              </div>
            </dl>
            <p class="cash">
              <span class="mark" aria-hidden="true"><ui-icon name="tick" /></span>
              <span>{{ o.payment }}</span>
            </p>
            @if (o.invoice) {
              <a class="lk file" [href]="invoiceFile(o.number)" download>
                <ui-icon name="download" />Download the invoice (PDF)
              </a>
            }
            @if (o.returning?.creditNote) {
              <a class="lk file" [href]="creditNoteFile(o.number)" download>
                <ui-icon name="download" />Download the credit note of your return (PDF)
              </a>
            }
            @if (o.status !== 'WAITING' && o.status !== 'LAPSED') {
              <a class="lk file" routerLink="/complaints/new" [queryParams]="{ order: o.number }">
                <ui-icon name="talk" />Something wrong? Make a complaint
              </a>
            }
          </aside>
        </div>
      }
    </div>
  `,
  styles: `
    .page {
      display: grid;
      gap: 16px;
      align-content: start;
      padding-block: clamp(16px, 4vw, 40px) clamp(24px, 5vw, 56px);
    }
    p {
      margin: 0;
    }
    .back {
      justify-self: start;
      display: inline-flex;
      align-items: center;
      gap: 6px;
    }
    .back ui-icon {
      width: 18px;
      height: 18px;
    }
    .number,
    .money,
    dd {
      font-variant-numeric: tabular-nums;
    }
    .number {
      letter-spacing: 0.02em;
    }
    .lone {
      display: grid;
      gap: 12px;
      justify-items: start;
      width: min(100%, 480px);
    }
    .grid {
      display: grid;
      grid-template-columns: minmax(0, 1fr) 340px;
      gap: 24px;
      align-items: start;
    }
    .main {
      display: grid;
      gap: 16px;
    }
    .main .panel,
    .sum {
      display: grid;
      gap: 12px;
      align-content: start;
      justify-items: start;
    }
    .main .h,
    .sum .h {
      margin: 0;
    }
    .when {
      display: flex;
      align-items: center;
      gap: 10px;
    }
    .when ui-icon {
      width: 24px;
      height: 24px;
      flex: none;
    }
    .lines {
      list-style: none;
      margin: 0;
      padding: 0;
      width: 100%;
    }
    .lines li {
      display: grid;
      grid-template-columns: 64px minmax(0, 1fr) auto;
      gap: 12px;
      align-items: start;
      padding: 12px 0;
      border-bottom: 1px solid var(--line);
    }
    .lines li:first-child {
      padding-top: 0;
    }
    .lines li:last-child {
      border-bottom: 0;
      padding-bottom: 0;
    }
    .pic {
      display: block;
      width: 64px;
      aspect-ratio: 1;
      border-radius: var(--radius);
      overflow: hidden;
      background: var(--s3);
    }
    .what {
      display: flex;
      flex-direction: column;
      gap: 2px;
      min-height: var(--tap);
      text-decoration: none;
      overflow-wrap: anywhere;
    }
    .t {
      font-weight: 500;
    }
    .end {
      display: grid;
      justify-items: end;
      gap: 2px;
      white-space: nowrap;
    }
    address {
      font-style: normal;
      padding: 12px 16px;
      border-radius: var(--radius);
      background: var(--s1);
      overflow-wrap: anywhere;
      justify-self: stretch;
    }
    .sum {
      position: sticky;
      top: calc(var(--head) + 16px);
    }
    dl {
      display: grid;
      gap: 4px;
      margin: 0;
      width: 100%;
    }
    dl div {
      display: flex;
      justify-content: space-between;
      gap: 12px;
    }
    dd {
      margin: 0;
    }
    .door {
      font-weight: 700;
      font-size: 18px;
      line-height: 28px;
      padding-top: 8px;
      margin-top: 4px;
      border-top: 1px solid var(--line);
    }
    .cash {
      display: flex;
      align-items: center;
      gap: 8px;
      font-weight: 600;
    }
    .mark {
      width: 24px;
      height: 24px;
      border-radius: 50%;
      background: var(--acc);
      color: var(--on);
      display: grid;
      place-items: center;
    }
    .mark ui-icon {
      width: 16px;
      height: 16px;
    }
    .file {
      display: inline-flex;
      align-items: center;
      gap: 6px;
    }
    .file ui-icon {
      width: 18px;
      height: 18px;
      flex: none;
    }
    .small {
      font-size: 14px;
      line-height: 20px;
    }
    .rise {
      animation: rise var(--t-move) var(--ease);
    }
    .track {
      display: flex;
      flex-wrap: wrap;
      gap: 8px 20px;
      margin: 12px 0 0;
      padding: 0;
      list-style: none;
    }
    .track li {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      color: var(--muted, #666);
    }
    .track .dot {
      width: 10px;
      height: 10px;
      border-radius: 50%;
      border: 2px solid currentColor;
    }
    .track .done {
      color: inherit;
      font-weight: 600;
    }
    .track .done .dot {
      background: currentColor;
    }
    .ask {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 8px 12px;
    }
    .state > .btn,
    .ask {
      margin-top: 12px;
    }
    .wait {
      animation: wait 0.6s 0.3s ease-in-out infinite alternate both;
    }
    @media (max-width: 860px) {
      .grid {
        grid-template-columns: minmax(0, 1fr);
        gap: 16px;
      }
      .sum {
        position: static;
      }
    }
  `,
})
export class OrderScreen {
  /** From the address: /orders/4H7K2M9P. */
  readonly number = input.required<string>();

  protected readonly account = inject(Account);
  private readonly orders = inject(Orders);

  /** Null until the server has said. */
  protected readonly order = signal<OrderPage | null>(null);
  protected readonly missing = signal(false);
  protected readonly failed = signal('');
  protected readonly count = computed(() => counted(this.order()?.lines ?? []));

  protected readonly asking = signal(false);
  protected readonly busy = signal(false);
  protected readonly said = signal('');
  protected readonly STEPS: Readonly<Record<string, string>> = {
    CONFIRMED: 'Confirmed',
    PACKED: 'Packed',
    SHIPPED: 'With the courier',
    OUT: 'Out for delivery',
    DELIVERED: 'Delivered',
    RETURNING: 'Not delivered',
  };

  protected readonly isZero = isZero;
  protected readonly placedOn = placedOn;

  /** Why the parcel was not delivered, as the courier says it. */
  protected undelivered(o: OrderPage): string {
    switch (o.notDelivered) {
      case 'REFUSED':
        return 'The courier says the parcel was refused at the door.';
      case 'AWAY':
        return 'The courier says nobody was there to take the parcel.';
      case 'ADDRESS':
        return 'The courier could not find the address.';
      default:
        return 'The courier could not deliver the parcel.';
    }
  }
  protected readonly arrives = arrives;

  /** Each load is its own: an answer to an older question does not overwrite a newer one. */
  private asked = 0;

  constructor() {
    if (!isPlatformBrowser(inject(PLATFORM_ID))) return;
    // another order in the address is another page
    effect(() => {
      this.number();
      untracked(() => {
        this.order.set(null);
        this.missing.set(false);
        void this.load();
      });
    });
    // signed in or out in another tab, or the tab seen again: the order is asked for afresh, as the account sees it
    let before: Shopper | null = null;
    effect(() => {
      const me = this.account.me();
      if (before && me && me !== before) untracked(() => void this.load());
      before = me;
    });
  }

  protected async load(): Promise<void> {
    const mine = ++this.asked;
    this.failed.set('');
    try {
      const order = await this.orders.order(this.number());
      if (mine !== this.asked) return;
      this.missing.set(false);
      this.order.set(order);
    } catch (e) {
      if (mine !== this.asked) return;
      if (e instanceof Refused && e.status === 404) {
        // not this browser's, or not this account's any more
        this.order.set(null);
        this.missing.set(true);
      } else if (!this.order()) {
        this.failed.set(e instanceof Refused ? e.message : 'That did not work. Please try again.');
      }
    }
  }

  /** Cancels the order; when it has left the shop meanwhile, says so and shows it as it is now. */
  protected async cancel(): Promise<void> {
    this.busy.set(true);
    this.said.set('');
    try {
      this.order.set(await this.orders.cancel(this.number()));
      this.asking.set(false);
    } catch (e) {
      this.said.set(e instanceof Refused ? e.message : 'That did not work. Please try again.');
      void this.load();
    } finally {
      this.busy.set(false);
    }
  }

  /** The order after a step of its return; a load still on its way is older, and is not shown. */
  protected took(page: OrderPage): void {
    ++this.asked;
    this.missing.set(false);
    this.order.set(page);
  }

  /** The invoice of the order as a PDF: the server sends it as a file to save, made when the order was packed. */
  protected invoiceFile(number: string): string {
    return `/api/shop/orders/${encodeURIComponent(number)}/invoice`;
  }

  /** The credit note of its return as a PDF, made when the money was sent: it lowers the invoice by what came back. */
  protected creditNoteFile(number: string): string {
    return `/api/shop/orders/${encodeURIComponent(number)}/credit-note`;
  }

  /** The colour and size the product page opens with. */
  protected kind(l: OrderLine): Record<string, string> {
    return l.size ? { colour: l.colour, size: l.size } : { colour: l.colour };
  }
}
