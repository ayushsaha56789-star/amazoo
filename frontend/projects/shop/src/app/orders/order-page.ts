import { DOCUMENT, isPlatformBrowser } from '@angular/common';
import { Component, computed, DestroyRef, effect, inject, input, PLATFORM_ID, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Icon, isZero, type OrderLine, type OrderPage, type Paying, Photo, Rupees, type Shopper, Sentence } from 'ui';

import { Account } from '../core/account';
import { Refused } from '../core/api';
import { Orders } from '../core/orders';
import { backFromPaying, goPay } from '../core/paying';
import { SendBack } from './send-back';
import { arrives, counted, placedOn, timeOf } from './when';
import { T, Tx, injectWords, w } from '../words/t';

/**
 * While a payment may be under way, the page asks how it stands this many times every 3 seconds, which is as often as
 * the server asks the payment company, and then this many times every 30 seconds: 2 minutes, then 20 more.
 */
const QUICK = 40;
const SLOW = 40;

/** Said when the shopper came back from paying, and no payment is under way any more. */
const NOT_THROUGH = w('The payment did not go through. Nothing was paid: you can pay again.');

/**
 * One order, as a bill: what was ordered, each at the price it was ordered at, where it goes, and how it is paid: in
 * cash at the door, or online. The amount is the one the cart and the checkout said. An order paid online that waits
 * for its money is paid from here, and the page the shopper comes back to from paying checks the payment until it
 * hears. Only the browser asks: the page from the server waits for it.
 */
@Component({
  selector: 'shop-order',
  imports: [RouterLink, Icon, Photo, Rupees, SendBack, T, Sentence, Tx],
  host: { '(window:pageshow)': 'shownAgain($event)' },
  template: `
    <div class="in page">
      <a class="lk back" routerLink="/orders"><ui-icon name="back" />{{ 'Your orders' | t }}</a>
      <h1 class="d" tabindex="-1"><ui-t [text]="'Order {0}' | t"><ng-template><span class="number">{{ number() }}</span></ng-template></ui-t></h1>
      @let o = order();
      @if (!o) {
        @if (missing()) {
          <div class="panel lone" animate.enter="rise">
            <p class="h">{{ 'We cannot find this order.' | t }}</p>
            @if (account.signedIn()) {
              <p class="m">{{ 'It is not one of the orders of this account.' | t }}</p>
            } @else {
              <p class="m">
                <ui-t [text]="'It may have been placed on another phone or computer. A browser also stops showing an order 30 days after it was delivered or cancelled. {0} with the number it was placed with to see it.' | t"><ng-template><a class="lk" routerLink="/account" [state]="{ then: '/orders/' + number() }">{{ 'Sign in' | t }}</a></ng-template></ui-t>
              </p>
            }
            <a class="btn p" routerLink="/orders">{{ 'See your orders' | t }}</a>
          </div>
        } @else if (failed(); as f) {
          <div class="panel lone" animate.enter="rise">
            <p class="err" role="status">{{ f | tx }}</p>
            <button class="btn" type="button" (click)="load()">{{ 'Try again' | t }}</button>
          </div>
        } @else {
          <p class="m wait">{{ 'One moment…' | t }}</p>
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
                  <h2 class="h" id="state">{{ 'Cancelled' | t }}</h2>
                  @if (o.cancelled?.by === 'SHOP') {
                    <p>{{ 'We are sorry, we had to cancel this order. {reason}' | t: { reason: (o.cancelled?.reason) } }}</p>
                  } @else {
                    <p>{{ 'You cancelled this order.' | t }}</p>
                  }
                  @if (o.paid) {
                    <p class="m">{{ 'The {door} you paid goes back to how you paid, within 5 to 7 working days.' | t: { door: (t.door | rupees) } }}</p>
                  } @else {
                    <p class="m">{{ 'There is nothing to pay.' | t }}</p>
                  }
                }
                @case ('RETURNING') {
                  <h2 class="h" id="state">{{ 'Not delivered' | t }}</h2>
                  <p>{{ undelivered(o) }}</p>
                  @if (o.paid) {
                    <p class="m">
                      {{ 'It comes back to us, and the {door} you paid goes back to how you paid, within 5 to 7 working days.' | t: { door: (t.door | rupees) } }}
                    </p>
                  } @else {
                    <p class="m">{{ 'It comes back to us, and there is nothing to pay.' | t }}</p>
                  }
                }
                @case ('DELIVERED') {
                  <h2 class="h when" id="state"><ui-icon name="tick" /><span>{{ 'Delivered' | t }}</span></h2>
                  <p class="m">{{ 'Placed {placedOn}. Thank you for shopping with us!' | t: { placedOn: placedOn(o.placedAt) } }}</p>
                }
                @case ('WAITING') {
                  @if (o.pay === 'ONLINE' && o.checked) {
                    <h2 class="h" id="state">{{ 'Not paid yet' | t }}</h2>
                    @if (checking()) {
                      <p class="wait" role="status">{{ 'Checking your payment with the bank…' | t }}</p>
                      <p class="m">{{ 'Did you not pay? You can go on paying.' | t }}</p>
                      <button class="btn" type="button" (click)="pay(o)" [disabled]="busy()">{{ 'Go on paying' | t }}</button>
                    } @else {
                      @if (late()) {
                        <p role="status">
                          {{ 'We have not heard from the bank yet. If money was taken, this page shows your order as paid within a few minutes.' | t }}
                        </p>
                      }
                      <p>
                        {{ 'Pay {door} online to place this order.' | t: { door: (t.door | rupees) } }}
                        @if (o.until; as u) {
                          {{ 'We keep your things for you until {timeOf}.' | t: { timeOf: timeOf(u) } }}
                        }
                      </p>
                      <button class="btn p" type="button" (click)="pay(o)" [disabled]="busy()">
                        @if (busy()) {
                          {{ 'Taking you to pay…' | t }}
                        } @else if (paying()?.standing === 'PAYING') {
                          {{ 'Go on paying' | t }}
                        } @else {
                          {{ 'Pay {door}' | t: { door: (t.door | rupees) } }}
                        }
                      </button>
                    }
                  } @else {
                    <h2 class="h" id="state">{{ 'Not placed yet' | t }}</h2>
                    @if (o.pay === 'ONLINE') {
                      <p><ui-t [text]="'It waits for the code we texted to {0}. Type the code at the checkout, and then you pay.' | t"><ng-template><b>{{ o.phone }}</b></ng-template></ui-t></p>
                    } @else {
                      <p><ui-t [text]="'It waits for the code we texted to {0}. Type the code at the checkout to place it.' | t"><ng-template><b>{{ o.phone }}</b></ng-template></ui-t></p>
                    }
                    <a class="btn" routerLink="/checkout">{{ 'Back to the checkout' | t }}</a>
                  }
                }
                @case ('LAPSED') {
                  <h2 class="h" id="state">{{ 'Not placed' | t }}</h2>
                  @if (o.pay === 'ONLINE' && o.checked) {
                    <p>{{ 'It was not paid in time, so this order was not placed.' | t }}</p>
                    @if (paying()?.standing === 'GOING_BACK') {
                      <p class="m">{{ 'The money you paid came too late. It goes back to how you paid, within 5 to 7 working days.' | t }}</p>
                    } @else {
                      <p class="m">{{ 'Nothing is paid.' | t }}</p>
                    }
                  } @else {
                    <p>{{ 'The code was not typed within 15 minutes, so this order was not placed. Nothing is paid.' | t }}</p>
                  }
                  <a class="btn" routerLink="/cart">{{ 'Go to your cart' | t }}</a>
                }
                @default {
                  <h2 class="h when" id="state">
                    <ui-icon name="van" />
                    @if (o.status === 'OUT') {
                      <span>{{ 'Out for delivery today' | t }}</span>
                    } @else {
                      <span><ui-t [text]="arrives(o.arrival.date) === 'Arrives' ? ('Arrives {0}' | t) : ('Due {0}' | t)"><ng-template>{{ o.arrival.label | tx }}</ng-template></ui-t></span>
                    }
                  </h2>
                  @if (o.paid) {
                    <p class="m">
                      {{ 'Placed {placedOn}. Paid {door} online: there is nothing to pay when the parcel comes.' | t: { placedOn: placedOn(o.placedAt), door: (t.door | rupees) } }}
                    </p>
                  } @else {
                    <p class="m">{{ 'Placed {placedOn}. Pay {door} in cash when the parcel comes.' | t: { placedOn: placedOn(o.placedAt), door: (t.door | rupees) } }}</p>
                  }
                }
              }
              @if (o.track.length) {
                <ol class="track" [attr.aria-label]="'Where your order is' | t">
                  @for (s of o.track; track s.step) {
                    <li [class.done]="s.done">
                      <span class="dot" aria-hidden="true"></span>
                      <span>{{ STEPS[s.step] }}</span>
                      <span class="unseen">{{ s.done ? (', done' | t) : (', still to come' | t) }}</span>
                    </li>
                  }
                </ol>
              }
              @if (o.parcel; as p) {
                <p class="m">
                  {{ 'With {courier}, parcel number' | t: { courier: p.courier } }} <b>{{ p.tracking }}</b>.
                  @if (p.link) {
                    <a class="lk" [href]="p.link" target="_blank" rel="noopener">{{ 'Follow your parcel' | t }}</a>
                  }
                </p>
              }
              @if (o.canCancel) {
                @if (asking()) {
                  <div class="ask" role="group" [attr.aria-label]="'Cancel this order?' | t">
                    <p>{{ o.paid ? ('Cancel this order? Your money goes back to how you paid.' | t) : ('Cancel this order? You pay nothing.' | t) }}</p>
                    <button class="btn" type="button" (click)="cancel()" [disabled]="busy()">{{ 'Yes, cancel it' | t }}</button>
                    <button class="btn p" type="button" (click)="asking.set(false)">{{ 'No, keep it' | t }}</button>
                  </div>
                } @else {
                  <button class="btn" type="button" (click)="asking.set(true)">{{ 'Cancel order' | t }}</button>
                }
              }
              @if (said(); as w) {
                <p class="err" role="status">{{ w | tx }}</p>
              }
            </section>

            @if (o.returnBy || o.returning) {
              <shop-send-back [order]="o" (changed)="took($event)" />
            }

            <section class="panel" aria-labelledby="things" animate.enter="rise">
              <h2 class="h" id="things">{{ 'What you ordered' | t }}</h2>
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
                      <span class="m small">{{ l.colour }}@if (l.size) {<!---->{{ ', size {size}' | t: { size: l.size } }}}</span>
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
              <h2 class="h" id="where">{{ 'Where it goes' | t }}</h2>
              <address>
                {{ a.name }}<br />
                {{ a.house }}<br />
                @if (a.area.trim()) {
                  {{ a.area }}<br />
                }
                {{ a.city }}, {{ a.state }} {{ a.pin }}
              </address>
              <p class="m small">{{ 'Mobile number {phone}' | t: { phone: o.phone } }}</p>
            </section>
          </div>

          <aside class="panel sum" aria-labelledby="pay" animate.enter="rise">
            <h2 class="h" id="pay">{{ 'Payment' | t }}</h2>
            <dl>
              <div>
                <dt>{{ 'Items ({count})' | t: { count: count() } }}</dt>
                <dd>{{ t.items | rupees }}</dd>
              </div>
              @if (o.discount; as d) {
                <div class="off">
                  <dt>{{ 'Coupon {coupon}' | t: { coupon: d.coupon } }}</dt>
                  <dd>−{{ d.off | rupees }}</dd>
                </div>
              }
              <div>
                <dt>{{ 'Delivery' | t }}</dt>
                <dd>{{ isZero(t.delivery) ? ('Free' | t) : (t.delivery | rupees) }}</dd>
              </div>
              <div class="door">
                @if (o.status === 'CANCELLED' || o.status === 'RETURNING' || o.status === 'BACK' || o.status === 'LAPSED') {
                  @if (o.paid) {
                    <dt>{{ 'Goes back to you' | t }}</dt>
                    <dd>{{ t.door | rupees }}</dd>
                  } @else {
                    <dt>{{ 'To pay' | t }}</dt>
                    <dd>{{ 'Nothing' | t }}</dd>
                  }
                } @else if (o.paid) {
                  <dt>{{ 'Paid online' | t }}</dt>
                  <dd>{{ t.door | rupees }}</dd>
                } @else if (o.status === 'DELIVERED') {
                  <dt>{{ 'Paid in cash' | t }}</dt>
                  <dd>{{ t.door | rupees }}</dd>
                } @else if (o.pay === 'ONLINE') {
                  <dt>{{ 'To pay online' | t }}</dt>
                  <dd>{{ t.door | rupees }}</dd>
                } @else {
                  <dt>{{ 'To pay in cash' | t }}</dt>
                  <dd>{{ t.door | rupees }}</dd>
                }
              </div>
            </dl>
            <p class="cash">
              @if (o.pay === 'CASH' || o.paid) {
                <span class="mark" aria-hidden="true"><ui-icon name="tick" /></span>
              }
              <span>{{ o.payment | tx }}</span>
            </p>
            @if (o.invoice) {
              <a class="lk file" [href]="invoiceFile(o.number)" download>
                <ui-icon name="download" />{{ 'Download the invoice (PDF)' | t }}
              </a>
            }
            @if (o.returning?.creditNote) {
              <a class="lk file" [href]="creditNoteFile(o.number)" download>
                <ui-icon name="download" />{{ 'Download the credit note of your return (PDF)' | t }}
              </a>
            }
            @if (o.status !== 'WAITING' && o.status !== 'LAPSED') {
              <a class="lk file" routerLink="/complaints/new" [queryParams]="{ order: o.number }">
                <ui-icon name="talk" />{{ 'Something wrong? Make a complaint' | t }}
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
    .off dd {
      font-weight: 600;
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
    /* while the bank is asked: the words stay as they are, easy to read at every moment, and a small violet dot before
       them breathes */
    .wait {
      display: flex;
      align-items: center;
      gap: 10px;
    }
    .wait::before {
      content: '';
      flex: none;
      width: 8px;
      height: 8px;
      border-radius: 50%;
      background: var(--acc);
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
  private readonly words = injectWords();

  readonly number = input.required<string>();

  protected readonly account = inject(Account);
  private readonly orders = inject(Orders);
  private readonly router = inject(Router);
  private readonly document = inject(DOCUMENT);

  /** Null until the server has said. */
  protected readonly order = signal<OrderPage | null>(null);
  protected readonly missing = signal(false);
  protected readonly failed = signal('');
  protected readonly count = computed(() => counted(this.order()?.lines ?? []));

  protected readonly asking = signal(false);
  protected readonly busy = signal(false);
  protected readonly said = signal('');

  /** How paying an order paid online stands, while it waits for its money or lapsed: null until the server said. */
  protected readonly paying = signal<Paying | null>(null);
  /** Back from the page of the payment company: the page checks the payment, for 2 minutes at most. */
  protected readonly checking = signal(false);
  /** Nothing was heard of the payment in those 2 minutes. */
  protected readonly late = signal(false);
  protected readonly STEPS: Readonly<Record<string, string>> = {
    CONFIRMED: this.words.t('Confirmed'),
    PACKED: this.words.t('Packed'),
    SHIPPED: this.words.t('With the courier'),
    OUT: this.words.t('Out for delivery'),
    DELIVERED: this.words.t('Delivered'),
    RETURNING: this.words.t('Not delivered'),
  };

  protected readonly isZero = isZero;
  protected readonly placedOn = placedOn;
  protected readonly timeOf = timeOf;

  /** Why the parcel was not delivered, as the courier says it. */
  protected undelivered(o: OrderPage): string {
    switch (o.notDelivered) {
      case 'REFUSED':
        return this.words.t('The courier says the parcel was refused at the door.');
      case 'AWAY':
        return this.words.t('The courier says nobody was there to take the parcel.');
      case 'ADDRESS':
        return this.words.t('The courier could not find the address.');
      default:
        return this.words.t('The courier could not deliver the parcel.');
    }
  }
  protected readonly arrives = arrives;

  /** Each load is its own: an answer to an older question does not overwrite a newer one. */
  private asked = 0;
  /** The next question about paying. */
  private timer: ReturnType<typeof setTimeout> | undefined;
  /** The order that was asked for again once its money came: not again, whatever the answer. */
  private reloaded = '';

  constructor() {
    const destroyed = inject(DestroyRef);
    if (!isPlatformBrowser(inject(PLATFORM_ID))) return;
    // no question is asked any more, and no answer is shown
    destroyed.onDestroy(() => {
      ++this.asked;
      clearTimeout(this.timer);
    });
    // the checkout could not take the shopper to pay, and says why here
    const state = this.router.currentNavigation()?.extras.state as { said?: unknown } | undefined;
    let carried = typeof state?.said === 'string' ? state.said : '';
    // another order in the address is another page
    effect(() => {
      const number = this.number();
      untracked(() => {
        this.order.set(null);
        this.missing.set(false);
        this.said.set(carried);
        carried = '';
        this.paying.set(null);
        this.late.set(false);
        this.checking.set(backFromPaying(number));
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
      void this.watch(order, mine);
    } catch (e) {
      if (mine !== this.asked) return;
      // nothing is checked any more: the page shows the order as it was, with its button to pay
      this.checking.set(false);
      if (e instanceof Refused && e.status === 404) {
        // not this browser's, or not this account's any more
        this.order.set(null);
        this.missing.set(true);
      } else if (!this.order()) {
        this.failed.set(e instanceof Refused ? e.message : this.words.t('That did not work. Please try again.'));
      }
    }
  }

  /**
   * How paying stands, for an order paid online that waits for its money, or lapsed. While a payment may be under way,
   * the page asks again, and once the money came, it shows the order as it is now.
   */
  private async watch(order: OrderPage, mine: number): Promise<void> {
    clearTimeout(this.timer);
    const waits =
      order.pay === 'ONLINE' && order.checked && !order.paid && (order.status === 'WAITING' || order.status === 'LAPSED');
    if (!waits) {
      this.paying.set(null);
      this.checking.set(false);
      this.late.set(false);
      return;
    }
    const back = this.checking();
    for (let asked = 1; ; asked++) {
      let paying: Paying;
      try {
        paying = await this.orders.paying(order.number);
      } catch {
        // the page shows the order as it is, with its button to pay
        if (mine === this.asked) this.checking.set(false);
        return;
      }
      if (mine !== this.asked) return;
      this.paying.set(paying);
      if (paying.standing === 'PAID') {
        this.checking.set(false);
        if (this.reloaded !== order.number) {
          this.reloaded = order.number;
          void this.load();
        }
        return;
      }
      if (paying.standing !== 'PAYING') {
        // no payment is under way any more: the one the shopper came back from did not go through
        if (back && paying.standing === 'NOT_PAID') this.said.set(NOT_THROUGH);
        this.checking.set(false);
        this.late.set(false);
        return;
      }
      if (asked === QUICK && back) {
        this.checking.set(false);
        this.late.set(true);
      }
      if (asked >= QUICK + SLOW) return;
      await new Promise<void>((done) => (this.timer = setTimeout(done, asked < QUICK ? 3_000 : 30_000)));
      if (mine !== this.asked) return;
    }
  }

  /** On to the page of the payment company, which sends the shopper back here. */
  protected async pay(o: OrderPage): Promise<void> {
    this.busy.set(true);
    this.said.set('');
    try {
      const started = await this.orders.pay(o.number);
      // the tab goes there: the button stays as it is meanwhile
      goPay(this.document, o.number, started.url);
    } catch (e) {
      this.busy.set(false);
      this.said.set(e instanceof Refused ? e.message : this.words.t('That did not work. Please try again.'));
      void this.load();
    }
  }

  /**
   * The browser showed this page again as it was, such as with its Back button from the page of the payment company:
   * the order is asked for afresh, and checked when the shopper went to pay it.
   */
  protected shownAgain(event: Event): void {
    if (!(event as PageTransitionEvent).persisted) return;
    this.busy.set(false);
    this.late.set(false);
    if (backFromPaying(this.number())) this.checking.set(true);
    void this.load();
  }

  /** Cancels the order; when it has left the shop meanwhile, says so and shows it as it is now. */
  protected async cancel(): Promise<void> {
    this.busy.set(true);
    this.said.set('');
    try {
      this.order.set(await this.orders.cancel(this.number()));
      this.asking.set(false);
    } catch (e) {
      this.said.set(e instanceof Refused ? e.message : this.words.t('That did not work. Please try again.'));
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
