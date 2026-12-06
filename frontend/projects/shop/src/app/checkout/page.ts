import { isPlatformBrowser } from '@angular/common';
import {
  afterNextRender,
  Component,
  computed,
  DestroyRef,
  DOCUMENT,
  effect,
  ElementRef,
  inject,
  Injector,
  PLATFORM_ID,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import {
  type CartLine,
  type CheckoutPage,
  Icon,
  type InboxText,
  isZero,
  Messages,
  Photo,
  type Placed,
  rupees,
  Rupees,
} from 'ui';

import { CouponBox } from '../cart/coupon';
import { Account } from '../core/account';
import { Refused } from '../core/api';
import { Cart } from '../core/cart';
import { newKey } from '../core/lists';
import { Orders, Wrong } from '../core/orders';
import { goPay, wentToPay } from '../core/paying';
import { Pin } from '../core/pin';
import { inWords, pick, sixDigits, ten } from '../core/typed';

/** What is typed into the boxes, in the order they are on the page. */
interface Typed {
  pin: string;
  name: string;
  house: string;
  area: string;
  city: string;
  state: string;
  phone: string;
}
type Box = keyof Typed;
const BOXES: readonly Box[] = ['pin', 'name', 'house', 'area', 'city', 'state', 'phone'];
const EMPTY: Typed = { pin: '', name: '', house: '', area: '', city: '', state: '', phone: '' };

/** Where what was typed waits, in this tab only, until the order is placed: a reload or a failure loses nothing. */
const KEPT = 'checkout';

/** The server's own words, so that a box says the same before the order is sent as after. */
const SAY: Readonly<Record<Exclude<Box, 'area'>, string>> = {
  pin: 'A PIN code has 6 digits.',
  name: 'Please write the name of the person who takes the parcel.',
  house: 'Please write the house or flat, and the building.',
  city: 'Please write the town or city.',
  state: 'Please choose the state.',
  phone: 'Type a 10-digit mobile number, such as 98765 43210.',
};
/** What the server says once the things are not held any more. */
const LATE = 'The 15 minutes are over. Please place the order again.';

type Said = Partial<Record<Box | 'code', string>>;

/**
 * The checkout: where the parcel goes, how it is paid, and the phone. One button places the order; a guest then
 * confirms it with the code texted to the phone, while the things are held for 15 minutes. An order paid online is
 * paid next, on the page of the payment company, which sends the shopper back to the order's page. What was typed stays when
 * something fails, and the cart, the prices and the stock are asked for afresh whenever they may have changed. Only the
 * browser asks: the page from the server waits for it.
 */
@Component({
  selector: 'shop-checkout',
  imports: [RouterLink, CouponBox, Icon, Photo, Rupees],
  host: { '(window:pageshow)': 'shownAgain($event)' },
  template: `
    <div class="in page">
      <h1 #heading class="d" tabindex="-1">{{ step() === 'done' ? 'Thank you' : 'Checkout' }}</h1>
      @let p = page();
      @if (!p) {
        @if (failed(); as f) {
          <div class="panel lone" animate.enter="rise">
            <p class="err" role="status">{{ f }}</p>
            <button class="btn" type="button" (click)="start()">Try again</button>
          </div>
        } @else {
          <p class="m wait">One moment…</p>
        }
      } @else if (step() === 'done') {
        @let o = placed()!;
        @let a = sent();
        <section class="panel done" aria-labelledby="done" animate.enter="rise">
          <span class="seal" aria-hidden="true">
            <svg viewBox="0 0 24 24"><path pathLength="1" d="M4 12.5l5.5 5.5L20 7" /></svg>
          </span>
          <h2 class="h" id="done">Your order is placed.</h2>
          <p>Order number <b class="number">{{ o.number }}</b></p>
          <p>It arrives on <b>{{ o.arrival.label }}</b> at</p>
          <address>
            {{ a.name }}<br />
            {{ a.house }}<br />
            @if (a.area.trim()) {
              {{ a.area }}<br />
            }
            {{ a.city }}, {{ a.state }} {{ sixDigits(a.pin) }}
          </address>
          @if (o.discount; as d) {
            <p>The coupon <b>{{ d.coupon }}</b> saved you <b>{{ d.off | rupees }}</b>.</p>
          }
          @if (o.pay === 'ONLINE') {
            <p>Paid <b>{{ o.total.door | rupees }}</b> online. There is nothing to pay when the parcel comes.</p>
          } @else {
            <p>Pay <b>{{ o.total.door | rupees }}</b> in cash when the parcel comes.</p>
          }
          @if (!account.signedIn()) {
            <div class="offer">
              <p>
                <b>See this order on any phone or computer.</b> Sign in with {{ o.phone }}. There is no password: we
                text you a code.
              </p>
              <a class="btn" routerLink="/account" [state]="{ phone: a.phone, then: '/orders/' + o.number }">
                Sign in with this number
              </a>
            </div>
          }
          <div class="next">
            <a class="btn p" routerLink="/">Keep shopping</a>
            <a class="btn" [routerLink]="['/orders', o.number]">See your order</a>
          </div>
        </section>
      } @else if (step() === 'pay') {
        <div class="panel lone" role="status" animate.enter="rise">
          <p class="h">Taking you to the page of our payment company…</p>
          <p class="m">We keep your things for you while you pay.</p>
        </div>
      } @else if (!p.cart.lines.length) {
        <div class="panel lone" animate.enter="rise">
          <p class="h">Your cart is empty.</p>
          <p class="m">Press + on anything you like, and it waits in your cart until you order it.</p>
          <a class="btn p" routerLink="/">Go to the shop</a>
        </div>
      } @else if (step() === 'code') {
        @let o = placed()!;
        <div class="pair">
          @if (over()) {
            <section class="panel step" aria-labelledby="late" animate.enter="rise">
              <h2 class="h" id="late">Confirm your order</h2>
              <p>The 15 minutes are over. Please place the order again.</p>
              <button id="again" class="btn p" type="button" (click)="again()">Place the order again</button>
              <button class="lk" type="button" (click)="back()">Change the address or number</button>
            </section>
          } @else {
            <form class="panel step" novalidate aria-labelledby="confirm" animate.enter="rise" (submit)="$event.preventDefault(); confirm()">
              <h2 class="h" id="confirm">Confirm your order</h2>
              @if (o.pay === 'ONLINE') {
                <p>We texted a code to <b>{{ o.phone }}</b>. Type it here, and then you pay.</p>
              } @else {
                <p>We texted a code to <b>{{ o.phone }}</b>. Type it here, and your order is placed.</p>
              }
              <p class="m">We keep your things for you for {{ held() }} more.</p>
              <div class="field">
                <label class="l" for="to-code">The code from the text</label>
                <input
                  #codeBox
                  id="to-code"
                  class="field-in code"
                  inputmode="numeric"
                  autocomplete="one-time-code"
                  placeholder="6 digits"
                  [value]="code()"
                  (input)="typedCode(codeBox.value)"
                  [attr.aria-invalid]="said().code ? true : null"
                  aria-describedby="to-code-said"
                />
              </div>
              <p class="err said" id="to-code-said" role="status">{{ said().code }}</p>
              <button class="btn p wide">{{ o.pay === 'ONLINE' ? 'Confirm and pay' : 'Confirm order' }}</button>
              <p class="again">
                @if (wait(); as left) {
                  <span class="m">You can ask for a new code in {{ left }}.</span>
                } @else {
                  <button class="lk" type="button" (click)="resend()">Send a new code</button>
                }
              </p>
              <button class="lk" type="button" (click)="back()">Change the address or number</button>
            </form>
          }
          @if (account.me()?.testInbox) {
            <aside class="panel inbox" aria-labelledby="inbox" animate.enter="rise">
              <h2 class="h" id="inbox">Test inbox</h2>
              <p class="m small">This test shop does not send texts yet. It shows them here instead.</p>
              @if (text(); as t) {
                <p class="text">{{ t.body }}</p>
                @if (!over() && codeIn(t); as found) {
                  <button class="btn s" type="button" (click)="use(found)">Use this code</button>
                }
              } @else {
                <p class="m">No text yet.</p>
              }
            </aside>
          }
        </div>
      } @else {
        @let t = p.cart.total;
        @let s = said();
        @let f = typed();
        <div class="grid">
          <form id="checkout" class="steps" novalidate (submit)="$event.preventDefault(); place()">
            <section class="panel" aria-labelledby="where" animate.enter="rise">
              <h2 class="h" id="where">Where should it go?</h2>
              <div class="boxes">
                <div class="field">
                  <label class="l" for="to-pin">PIN code</label>
                  <input
                    #pinBox
                    id="to-pin"
                    class="field-in short"
                    inputmode="numeric"
                    autocomplete="shipping postal-code"
                    placeholder="6 digits"
                    [value]="f.pin"
                    (input)="typedPin(pinBox.value)"
                    [attr.aria-invalid]="s.pin ? true : null"
                    aria-describedby="to-pin-said"
                  />
                  <p class="said" id="to-pin-said" role="status">
                    @if (s.pin) {
                      <span class="err">{{ s.pin }}</span>
                    } @else if (arrives(); as a) {
                      <span class="arrives" animate.enter="appear">
                        <ui-icon name="van" />
                        <span>Arrives <b>{{ a.label }}</b> in {{ a.place }}</span>
                      </span>
                    }
                  </p>
                </div>
                <div class="field">
                  <label class="l" for="to-name">Full name</label>
                  <input
                    #nameBox
                    id="to-name"
                    class="field-in"
                    autocomplete="shipping name"
                    maxlength="100"
                    [value]="f.name"
                    (input)="put('name', nameBox.value)"
                    [attr.aria-invalid]="s.name ? true : null"
                    aria-describedby="to-name-said"
                  />
                  <p class="err said" id="to-name-said">{{ s.name }}</p>
                </div>
                <div class="field">
                  <label class="l" for="to-house">House or flat, and building</label>
                  <input
                    #houseBox
                    id="to-house"
                    class="field-in"
                    autocomplete="shipping address-line1"
                    maxlength="200"
                    [value]="f.house"
                    (input)="put('house', houseBox.value)"
                    [attr.aria-invalid]="s.house ? true : null"
                    aria-describedby="to-house-said"
                  />
                  <p class="err said" id="to-house-said">{{ s.house }}</p>
                </div>
                <div class="field">
                  <label class="l" for="to-area">Street, area or landmark, if there is one</label>
                  <input
                    #areaBox
                    id="to-area"
                    class="field-in"
                    autocomplete="shipping address-line2"
                    maxlength="200"
                    [value]="f.area"
                    (input)="put('area', areaBox.value)"
                    [attr.aria-invalid]="s.area ? true : null"
                    aria-describedby="to-area-said"
                  />
                  <p class="err said" id="to-area-said">{{ s.area }}</p>
                </div>
                <div class="field half">
                  <label class="l" for="to-city">Town or city</label>
                  <input
                    #cityBox
                    id="to-city"
                    class="field-in"
                    autocomplete="shipping address-level2"
                    maxlength="100"
                    [value]="f.city"
                    (input)="put('city', cityBox.value)"
                    [attr.aria-invalid]="s.city ? true : null"
                    aria-describedby="to-city-said"
                  />
                  <p class="err said" id="to-city-said">{{ s.city }}</p>
                </div>
                <div class="field half">
                  <label class="l" for="to-state">State</label>
                  <select
                    #stateBox
                    id="to-state"
                    class="field-in pick"
                    autocomplete="shipping address-level1"
                    (change)="put('state', stateBox.value)"
                    [attr.aria-invalid]="s.state ? true : null"
                    aria-describedby="to-state-said"
                  >
                    <option value="" [selected]="!f.state">Choose…</option>
                    @for (state of p.states; track state) {
                      <option [value]="state" [selected]="state === f.state">{{ state }}</option>
                    }
                  </select>
                  <p class="err said" id="to-state-said">{{ s.state }}</p>
                </div>
              </div>
              <p class="m small">
                Your name and address go only to the courier that brings the parcel.
                <a class="lk" routerLink="/privacy">How we look after them</a>
              </p>
            </section>

            <section class="panel" aria-labelledby="pay" animate.enter="rise">
              <h2 class="h" id="pay">How you pay</h2>
              @if (p.online) {
                <div class="ways" role="radiogroup" aria-labelledby="pay">
                  <label class="way" [class.on]="online()">
                    <input id="pay-online" type="radio" name="pay" [checked]="online()" (change)="choose('ONLINE')" />
                    <span>
                      <b>Pay online now</b><br />
                      <span class="m">UPI, cards, net banking or wallets, on the page of our payment company.</span>
                    </span>
                  </label>
                  <label class="way" [class.on]="!online()" [class.off]="t.overCashLimit">
                    <input
                      id="pay-cash"
                      type="radio"
                      name="pay"
                      [checked]="!online()"
                      [disabled]="t.overCashLimit"
                      (change)="choose('CASH')"
                    />
                    <span>
                      <b>Cash on delivery</b><br />
                      @if (t.overCashLimit) {
                        <span class="m">Cash on delivery goes up to {{ t.cashLimit | rupees }}, so you pay this order online.</span>
                      } @else {
                        <span class="m">Pay {{ t.door | rupees }} in cash when the parcel comes. Nothing is paid now.</span>
                      }
                    </span>
                  </label>
                </div>
              } @else {
                <div class="cash">
                  <span class="mark" aria-hidden="true"><ui-icon name="tick" /></span>
                  <p>
                    <b>Cash on delivery</b><br />
                    <span class="m">Pay {{ t.door | rupees }} in cash when the parcel comes. Nothing is paid now.</span>
                  </p>
                </div>
              }
            </section>

            <section class="panel" aria-labelledby="phone" animate.enter="rise">
              <h2 class="h" id="phone">Your mobile number</h2>
              @if (p.phone && !other()) {
                <p>The order goes with <b>{{ p.phone }}</b>, the number you signed in with.</p>
                <button class="lk" type="button" (click)="useOther(true)">Use another number</button>
              } @else {
                <div class="field">
                  <label class="l" for="to-phone">Mobile number</label>
                  <div class="tel">
                    <span aria-hidden="true">+91</span>
                    <input
                      #phoneBox
                      id="to-phone"
                      class="field-in"
                      type="tel"
                      autocomplete="tel-national"
                      placeholder="98765 43210"
                      [value]="f.phone"
                      (input)="put('phone', phoneBox.value)"
                      [attr.aria-invalid]="s.phone ? true : null"
                      aria-describedby="to-phone-said to-phone-notice"
                    />
                  </div>
                  <p class="err said" id="to-phone-said">{{ s.phone }}</p>
                </div>
                <p class="m small" id="to-phone-notice">
                  We text a code to this number to confirm the order, and the courier may call it when the parcel
                  comes. It is never used for adverts.
                </p>
                @if (p.phone) {
                  <button class="lk" type="button" (click)="useOther(false)">Use {{ p.phone }}</button>
                }
              }
            </section>
          </form>

          <aside class="panel sum" aria-labelledby="yours" [class.loading]="loading() || cart.saving()">
            <div class="top">
              <h2 class="h" id="yours">Your order</h2>
              <button class="lk" type="button" (click)="cart.open.set(true)">Change</button>
            </div>
            <ul class="lines">
              @for (l of p.cart.lines; track l.variant) {
                <li>
                  <span class="pic">
                    @if (l.picture; as pic) {
                      <ui-photo [picture]="pic" sizes="56px" [quiet]="true" />
                    }
                  </span>
                  <span class="what">
                    <span>{{ l.name }}</span>
                    <span class="m small">{{ l.colour }}@if (l.size) {<!---->, size {{ l.size }}}</span>
                    @if (many(l)) {
                      <span class="m small">{{ many(l) }} × {{ l.each | rupees }}</span>
                    }
                    @if (note(l); as n) {
                      <span class="warn small">{{ n }}</span>
                    }
                  </span>
                  @if (many(l)) {
                    <b class="money">{{ l.sum | rupees }}</b>
                  }
                </li>
              }
            </ul>
            @let mine = cart.page();
            <shop-cart-coupon [coupon]="mine ? mine.total.coupon : t.coupon" />
            <dl>
              <div>
                <dt>Items ({{ counted() }})</dt>
                <dd>{{ t.items | rupees }}</dd>
              </div>
              @if (t.coupon?.off; as off) {
                <div class="off">
                  <dt>Coupon {{ t.coupon?.code }}</dt>
                  <dd>−{{ off | rupees }}</dd>
                </div>
              }
              <div>
                <dt>Delivery</dt>
                <dd>{{ isZero(t.delivery) ? 'Free' : (t.delivery | rupees) }}</dd>
              </div>
              <div class="door">
                <dt>{{ online() ? 'To pay now' : 'To pay in cash' }}</dt>
                <dd>{{ t.door | rupees }}</dd>
              </div>
            </dl>
            <div class="said" role="status">
              @if (t.overCashLimit && !p.online) {
                <p class="warn">Cash orders go up to {{ t.cashLimit | rupees }}. Take something out, or save it for later.</p>
              } @else if (problem(); as w) {
                <p class="warn">{{ w }}</p>
              } @else if (t.coupon?.why) {
                <p class="warn">The coupon {{ t.coupon?.code }} takes nothing off now. Remove it to order without it.</p>
              }
            </div>
            @if (look() || (t.overCashLimit && !p.online)) {
              <button class="btn s" type="button" (click)="cart.open.set(true)">Look at your cart</button>
            }
            <button
              class="btn p wide"
              form="checkout"
              [disabled]="cart.saving() || isZero(t.items) || (t.overCashLimit && !p.online) || !!t.coupon?.why"
            >
              {{ busy() ? 'Placing your order…' : 'Place order' }}
            </button>
            <p class="m small">
              @if (online()) {
                {{
                  p.phone && !other()
                    ? 'Next, you pay on the page of our payment company.'
                    : 'Next, you type the code we text you, and then you pay on the page of our payment company.'
                }}
              } @else {
                {{ p.phone && !other() ? 'Your order is placed at once.' : 'Next, you type the code we text you.' }}
              }
            </p>
            <p class="m small">
              Placing the order means you agree to our <a class="lk" routerLink="/terms">terms of use</a>.
            </p>
          </aside>
        </div>
      }
    </div>
  `,
  styles: `
    .page {
      display: grid;
      gap: 20px;
      align-content: start;
      padding-block: clamp(24px, 5vw, 56px);
    }
    .grid {
      display: grid;
      grid-template-columns: minmax(0, 1fr) 360px;
      gap: 24px;
      align-items: start;
    }
    .steps {
      display: grid;
      gap: 16px;
    }
    .steps .panel,
    .sum,
    .step,
    .inbox,
    .done,
    .lone {
      display: grid;
      gap: 12px;
      align-content: start;
    }
    .sum {
      position: sticky;
      top: calc(var(--head) + 16px);
    }
    .boxes {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: 12px 16px;
    }
    .field {
      display: grid;
      gap: 6px;
      grid-column: 1 / -1;
      align-content: start;
    }
    .field.half {
      grid-column: auto;
    }
    .short {
      max-width: 200px;
    }
    .pick {
      appearance: auto;
      padding-right: 8px;
    }
    .said {
      font-size: 14px;
      line-height: 20px;
      margin: 0;
    }
    .arrives {
      display: inline-flex;
      align-items: center;
      gap: 8px;
    }
    .arrives ui-icon {
      width: 24px;
      height: 20px;
      flex: none;
    }
    .tel {
      display: flex;
    }
    .tel span {
      display: grid;
      place-items: center;
      padding: 0 12px;
      border: 1px solid var(--bold);
      border-right: 0;
      border-radius: var(--radius) 0 0 var(--radius);
      background: var(--s3);
      font-weight: 600;
    }
    .tel input {
      border-radius: 0 var(--radius) var(--radius) 0;
      min-width: 0;
    }
    .cash {
      display: flex;
      gap: 12px;
      align-items: flex-start;
      padding: 12px;
      border: 2px solid var(--acc);
      border-radius: var(--radius);
    }
    .cash p {
      margin: 0;
    }
    .ways {
      display: grid;
      gap: 8px;
    }
    .way {
      display: flex;
      gap: 12px;
      align-items: flex-start;
      padding: 12px;
      border: 1px solid var(--bold);
      border-radius: var(--radius);
      cursor: pointer;
    }
    .way.on {
      padding: 11px;
      border: 2px solid var(--acc);
    }
    .way.off {
      cursor: default;
    }
    .way input {
      flex: none;
      width: 20px;
      height: 20px;
      margin: 2px 0 0;
      accent-color: var(--acc);
    }
    .mark {
      flex: none;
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
    .top {
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: 12px;
    }
    .lines {
      display: grid;
      gap: 12px;
      margin: 0;
      padding: 0 0 12px;
      border-bottom: 1px solid var(--line);
    }
    .lines li {
      display: grid;
      grid-template-columns: 56px minmax(0, 1fr) auto;
      gap: 12px;
      align-items: start;
    }
    .pic {
      display: block;
      width: 56px;
      aspect-ratio: 1;
      border-radius: var(--radius);
      overflow: hidden;
      background: var(--s3);
    }
    .what {
      display: grid;
      gap: 2px;
      overflow-wrap: anywhere;
    }
    .money,
    dd {
      font-variant-numeric: tabular-nums;
    }
    dl {
      display: grid;
      gap: 4px;
      margin: 0;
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
    }
    .loading dl {
      animation: wait 0.6s 0.15s ease-in-out infinite alternate both;
    }
    .warn {
      color: var(--sig);
      font-weight: 600;
    }
    .said .warn {
      font-size: 16px;
      line-height: 24px;
    }
    p {
      margin: 0;
    }
    .wide {
      width: 100%;
    }
    .small {
      font-size: 14px;
      line-height: 20px;
    }
    .pair {
      display: flex;
      flex-wrap: wrap;
      gap: 20px;
      align-items: start;
    }
    .step,
    .lone {
      width: min(100%, 480px);
      justify-items: start;
    }
    .step .field,
    .step .wide {
      width: 100%;
    }
    .inbox {
      width: min(100%, 360px);
      border-style: dashed;
      border-color: var(--bold);
    }
    .code {
      height: 56px;
      font-size: 24px;
      font-weight: 600;
      letter-spacing: 0.25em;
      font-variant-numeric: tabular-nums;
    }
    .code::placeholder {
      font-size: 16px;
      font-weight: 400;
      letter-spacing: normal;
    }
    .again {
      min-height: var(--tap);
      display: flex;
      align-items: center;
    }
    .text {
      padding: 12px;
      border-radius: var(--radius);
      background: var(--s1);
      overflow-wrap: anywhere;
    }
    .done {
      width: min(100%, 560px);
      justify-items: start;
    }
    .seal {
      width: 56px;
      height: 56px;
      border-radius: 50%;
      background: var(--acc);
      color: var(--on);
      display: grid;
      place-items: center;
      animation: pop var(--t-move) var(--ease) both;
    }
    .seal svg {
      width: 28px;
      height: 28px;
      fill: none;
      stroke: currentColor;
      stroke-width: 2.5;
      stroke-linecap: round;
      stroke-linejoin: round;
    }
    /* the tick is drawn once the seal is there: a dash as long as the line, moved off it, and then onto it */
    .seal path {
      stroke-dasharray: 1 2;
      animation: draw 300ms var(--ease) var(--t-move) both;
    }
    @keyframes draw {
      from {
        stroke-dashoffset: 1.05;
      }
      to {
        stroke-dashoffset: 0;
      }
    }
    .offer {
      display: grid;
      gap: 12px;
      justify-items: start;
      padding: 16px;
      border-radius: var(--radius);
      background: var(--s1);
      justify-self: stretch;
    }
    .next {
      display: flex;
      flex-wrap: wrap;
      gap: 12px;
    }
    .number {
      font-variant-numeric: tabular-nums;
      letter-spacing: 0.02em;
    }
    address {
      font-style: normal;
      padding: 12px 16px;
      border-radius: var(--radius);
      background: var(--s1);
      overflow-wrap: anywhere;
    }
    .rise {
      animation: rise var(--t-move) var(--ease);
    }
    .appear {
      animation: appear var(--t-move) var(--ease);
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
    @media (max-width: 520px) {
      .boxes {
        grid-template-columns: minmax(0, 1fr);
      }
      .short {
        max-width: none;
      }
    }
  `,
})
export class CheckoutScreen {
  private readonly orders = inject(Orders);
  private readonly router = inject(Router);
  protected readonly account = inject(Account);
  protected readonly cart = inject(Cart);
  private readonly pin = inject(Pin);
  private readonly messages = inject(Messages);
  private readonly document = inject(DOCUMENT);
  private readonly injector = inject(Injector);
  private readonly browser = isPlatformBrowser(inject(PLATFORM_ID));
  private readonly heading = viewChild.required<ElementRef<HTMLElement>>('heading');
  protected readonly isZero = isZero;
  protected readonly sixDigits = sixDigits;

  /** The boxes, the code, on the way to the payment company, or the thanks. */
  protected readonly step = signal<'form' | 'code' | 'pay' | 'done'>('form');
  /** The cart priced for the PIN code, with what the account knows. Null until the server said. */
  protected readonly page = signal<CheckoutPage | null>(null);
  protected readonly typed = signal<Typed>(EMPTY);
  /** A shopper who signed in sends the order to another number, which gets a code. */
  protected readonly other = signal(false);
  /** How the shopper chose to pay, where the shop takes money online. */
  protected readonly how = signal<'CASH' | 'ONLINE'>('CASH');
  /** What is wrong with a box, said under it. */
  protected readonly said = signal<Said>({});
  /** What is wrong with the cart or the total, said next to the button. */
  protected readonly problem = signal('');
  /** The cart is worth a look before ordering. */
  protected readonly look = signal(false);
  /** The page could not be had at all. */
  protected readonly failed = signal('');
  protected readonly busy = signal(false);
  protected readonly loading = signal(false);

  protected readonly placed = signal<Placed | null>(null);
  /** The address the order went to, for the thanks. */
  protected readonly sent = signal<Typed>(EMPTY);
  protected readonly code = signal('');
  protected readonly texts = signal<InboxText[]>([]);
  /** The server said the things are not held any more. */
  private readonly lapsed = signal(false);

  /** Until when the things are held, and when another code can be asked for. */
  private readonly until = signal(0);
  private readonly next = signal(0);
  private readonly now = signal(0);
  private timer?: ReturnType<typeof setInterval>;

  /** The same key places the same order once, however often it is sent: see Orders.place. */
  private key = newKey();
  /** The PIN code the page was asked for last, and the town and state that came with it. */
  private asked = '';
  private guessed = { city: '', state: '' };
  /** Every question to the server gets a number, so that an older answer cannot overwrite a newer one. */
  private tickets = 0;
  private loaded: Promise<void> = Promise.resolve();
  /** The code that was tried last, so that the same one is not sent again by itself. */
  private tried = '';

  protected readonly needsPhone = computed(() => !this.page()?.phone || this.other());

  /** The order is paid online: as the shopper chose, or as it is over the cash limit. Only where the shop can. */
  protected readonly online = computed(() => {
    const page = this.page();
    return !!page?.online && (this.how() === 'ONLINE' || page.cart.total.overCashLimit);
  });

  /** When the things arrive, once the PIN code that is typed has been checked. */
  protected readonly arrives = computed(() => {
    const cart = this.page()?.cart;
    const six = sixDigits(this.typed().pin);
    return cart?.arrival && six && cart.place.pin === six ? { label: cart.arrival.label, place: cart.place.name } : null;
  });

  /** How many things the amount is for: a thing that sold out stays in the cart, but is not paid for. */
  protected readonly counted = computed(() => (this.page()?.cart.lines ?? []).reduce((n, l) => n + this.many(l), 0));

  protected readonly held = computed(() => inWords(Math.max(0, Math.ceil((this.until() - this.now()) / 1000))));
  protected readonly wait = computed(() => {
    const seconds = Math.ceil((this.next() - this.now()) / 1000);
    return seconds > 0 ? inWords(seconds) : '';
  });
  protected readonly over = computed(() => this.lapsed() || (this.until() > 0 && this.now() >= this.until()));

  /** The newest text with a code for an order. */
  protected readonly text = computed(() => this.texts().find((t) => /code to confirm your order/.test(t.body)));

  constructor() {
    inject(DestroyRef).onDestroy(() => this.stop());
    if (!this.browser) return;
    // back from paying an order with the browser's Back button: the order's page checks the payment
    const went = wentToPay();
    if (went) {
      void this.router.navigate(['/orders', went], { replaceUrl: true });
      return;
    }
    void this.start();
    // the cart changed meanwhile, in the drawer or in another tab: the page shows what is true now
    effect(() => {
      const version = this.cart.page()?.version;
      if (version === undefined || this.cart.saving()) return;
      untracked(() => {
        const shown = this.page()?.cart.version;
        if (this.step() !== 'form' || shown === undefined || shown === version) return;
        this.problem.set('');
        this.look.set(false);
        void this.load();
      });
    });
  }

  /**
   * Takes up what was typed before in this tab, and asks for the page: for that PIN code, or else with the address of
   * the latest order. With neither, the PIN code given on the way goes in, and the page is asked for it.
   */
  protected async start(): Promise<void> {
    this.failed.set('');
    this.restore();
    await this.load();
    const given = this.pin.code();
    if (this.page() && !this.typed().pin && given) {
      this.keep({ ...this.typed(), pin: given });
      await this.load(given);
    }
  }

  protected put(box: Box, value: string): void {
    this.keep({ ...this.typed(), [box]: value });
    if (this.said()[box]) this.said.update((all) => without(all, box));
  }

  /** A PIN code is checked as soon as it has its six digits. */
  protected typedPin(value: string): void {
    this.put('pin', value);
    const six = sixDigits(value);
    if (six && six !== this.asked) void this.load(six);
  }

  protected choose(how: 'CASH' | 'ONLINE'): void {
    this.how.set(how);
    this.keep(this.typed());
  }

  protected useOther(other: boolean): void {
    this.other.set(other);
    this.keep(this.typed());
    this.said.update((all) => without(all, 'phone'));
    this.after(() => (other ? pick(this.document.getElementById('to-phone')) : undefined));
  }

  /** The one button. What is missing is said at its box before anything is sent. */
  protected async place(): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    try {
      await this.loaded;
      const page = this.page();
      if (!page) return;
      const wrong = this.check(page);
      const first = BOXES.find((box) => wrong[box]);
      if (first) {
        this.said.set(wrong);
        this.toBox(first);
        return;
      }
      this.problem.set('');
      this.look.set(false);
      const t = this.typed();
      const placed = await this.orders.place({
        key: this.key,
        version: page.cart.version,
        total: page.cart.total.door,
        pin: sixDigits(t.pin),
        name: t.name,
        house: t.house,
        area: t.area,
        city: t.city,
        state: t.state,
        phone: this.needsPhone() ? t.phone : undefined,
        pay: this.online() ? 'ONLINE' : 'CASH',
      });
      // the next press is another order, which takes the place of this one
      this.key = newKey();
      this.got(placed);
    } catch (e) {
      this.refused(e);
    } finally {
      this.busy.set(false);
    }
  }

  /** A code that is typed or filled in by the phone confirms the order as soon as it has its six digits. */
  protected typedCode(value: string): void {
    this.code.set(value);
    const six = sixDigits(value);
    if (six && six !== this.tried) void this.confirm();
  }

  protected use(code: string): void {
    this.code.set(code);
    void this.confirm();
  }

  protected async confirm(): Promise<void> {
    const placed = this.placed();
    if (this.busy() || !placed || this.over()) return;
    this.tried = sixDigits(this.code());
    this.busy.set(true);
    this.said.set({});
    try {
      this.got(await this.orders.confirm(placed.number, this.code()));
    } catch (e) {
      this.refused(e);
    } finally {
      this.busy.set(false);
    }
  }

  /** Texts another code, once the wait is over. */
  protected async resend(): Promise<void> {
    const placed = this.placed();
    if (this.busy() || !placed) return;
    this.busy.set(true);
    this.said.set({});
    try {
      const sent = await this.orders.code(placed.number);
      if (sent.status !== 'WAITING') {
        this.got(sent);
        return;
      }
      this.placed.set(sent);
      this.next.set(Date.now() + sent.again * 1000);
      this.now.set(Date.now());
      this.code.set('');
      this.tried = '';
      this.messages.say('A new code is on its way.');
      this.toBox('code');
      await this.readInbox();
    } catch (e) {
      this.refused(e);
    } finally {
      this.busy.set(false);
    }
  }

  /** Back to the boxes. The order that waits stays until the next one takes its place. */
  protected back(): void {
    this.step.set('form');
    this.stop();
    this.said.set({});
    this.lapsed.set(false);
    void this.load();
    this.toBox('pin');
  }

  /** After the 15 minutes: the same order once more, unless what it comes to changed meanwhile. */
  protected async again(): Promise<void> {
    const before = this.placed()?.total.door;
    this.back();
    await this.loaded;
    const now = this.page()?.cart.total;
    if (now && before && now.door !== before && !now.overCashLimit) {
      this.problem.set(`The total is ${rupees(now.door)} now. Please look at it again before you place the order.`);
      return;
    }
    await this.place();
  }

  protected codeIn(text: InboxText): string {
    return /\b\d{6}\b/.exec(text.body)?.[0] ?? '';
  }

  /** How many of a line are paid for. */
  protected many(l: CartLine): number {
    return l.stand === 'OK' ? l.quantity : l.stand === 'FEW' ? Math.min(l.quantity, l.left ?? 0) : 0;
  }

  protected note(l: CartLine): string | null {
    switch (l.stand) {
      case 'SOLD_OUT':
        return 'Sold out since you put it in. It is not counted.';
      case 'STOPPED':
        return 'No longer sold. It is not counted.';
      case 'FEW':
        return l.left ? `Only ${l.left} left, so ${l.left} ${l.left === 1 ? 'is' : 'are'} counted.` : 'Fewer are left.';
      default:
        return l.left ? `Only ${l.left} left.` : null;
    }
  }

  /** Asks for the page. A PIN code that is not served is said at its box, and the cart shows without it. */
  private load(pin = sixDigits(this.typed().pin)): Promise<void> {
    const ticket = ++this.tickets;
    this.asked = pin;
    this.loading.set(true);
    this.loaded = (async () => {
      try {
        const page = await this.orders.checkout(pin);
        if (ticket === this.tickets) this.take(page, pin);
      } catch (e) {
        if (ticket !== this.tickets) return;
        if (pin && e instanceof Wrong && e.fields['pin']) {
          this.said.update((all) => ({ ...all, pin: e.fields['pin'] }));
          await this.load('');
          return;
        }
        if (this.page()) this.problem.set(e instanceof Refused ? e.message : 'That did not work. Please try again.');
        else this.failed.set(e instanceof Refused ? e.message : 'That did not work. Please try again.');
      } finally {
        if (ticket === this.tickets) this.loading.set(false);
      }
    })();
    return this.loaded;
  }

  private take(page: CheckoutPage, pin: string): void {
    this.page.set(page);
    this.failed.set('');
    const typed = this.typed();
    if (pin) {
      this.said.update((all) => without(all, 'pin'));
      // the town and the state of the PIN code, unless the shopper wrote their own
      const city = page.city && (!typed.city.trim() || typed.city === this.guessed.city) ? page.city : typed.city;
      const state = page.state && (!typed.state || typed.state === this.guessed.state) ? page.state : typed.state;
      this.guessed = { city: page.city ?? '', state: page.state ?? '' };
      if (city !== typed.city || state !== typed.state) {
        this.keep({ ...typed, city, state });
        this.said.update((all) => without(without(all, 'city'), 'state'));
      }
    } else if (page.address && BOXES.every((box) => box === 'phone' || !typed[box].trim())) {
      // where the latest order went, to start from; the cart is priced for it already
      this.keep({ ...page.address, phone: typed.phone });
      this.asked = page.address.pin;
    }
  }

  /** What the server would say no to, said at once for every box. */
  private check(page: CheckoutPage): Said {
    const t = this.typed();
    const wrong: Said = {};
    if (!sixDigits(t.pin)) wrong.pin = SAY.pin;
    else if (this.said().pin) wrong.pin = this.said().pin;
    if (!t.name.trim()) wrong.name = SAY.name;
    if (!t.house.trim()) wrong.house = SAY.house;
    if (!t.city.trim()) wrong.city = SAY.city;
    if (!page.states.includes(t.state)) wrong.state = SAY.state;
    if (this.needsPhone() && ten(t.phone).length < 10) wrong.phone = SAY.phone;
    return wrong;
  }

  /** An answer about the order: on to the code, on to paying, or done. */
  private got(placed: Placed): void {
    this.placed.set(placed);
    if (placed.pay === 'ONLINE' && placed.status === 'WAITING' && placed.checked) {
      void this.toPay(placed);
      return;
    }
    if (placed.status !== 'WAITING' && placed.status !== 'LAPSED') {
      this.finish(placed);
      return;
    }
    this.lapsed.set(placed.status === 'LAPSED');
    this.until.set(Date.parse(placed.until));
    this.next.set(Date.now() + placed.again * 1000);
    this.code.set('');
    this.tried = '';
    this.said.set({});
    this.step.set('code');
    this.tick();
    this.toBox('code');
    void this.readInbox();
  }

  /**
   * On to the page of the payment company, which sends the shopper back to the order's page. When it cannot be had,
   * the order's page says so, with its button to pay.
   */
  private async toPay(placed: Placed): Promise<void> {
    this.step.set('pay');
    this.stop();
    this.forget();
    try {
      const started = await this.orders.pay(placed.number);
      goPay(this.document, placed.number, started.url);
    } catch (e) {
      const said = e instanceof Refused ? e.message : 'That did not work. Please try again.';
      void this.router.navigate(['/orders', placed.number], { state: { said } });
    }
  }

  /**
   * The browser showed this page again as it was, such as with its Back button from paying: on the way to pay, the
   * order's page checks the payment instead.
   */
  protected shownAgain(event: Event): void {
    const placed = this.placed();
    if ((event as PageTransitionEvent).persisted && this.step() === 'pay' && placed) {
      void this.router.navigate(['/orders', placed.number], { replaceUrl: true });
    }
  }

  private finish(placed: Placed): void {
    this.placed.set(placed);
    this.sent.set(this.typed());
    this.step.set('done');
    this.stop();
    this.forget();
    // the things left the cart
    void this.cart.load();
    this.after(() => this.heading().nativeElement.focus());
  }

  private refused(e: unknown): void {
    const fields = e instanceof Wrong ? e.fields : {};
    const box = Object.keys(fields)[0];
    const said = box ? fields[box] : e instanceof Refused ? e.message : 'That did not work. Please try again.';
    if (this.step() === 'code') {
      this.said.set({ code: said });
      if (said === LATE) this.lapsed.set(true);
      else this.toBox('code');
      return;
    }
    if (box === 'cart' || box === 'total') {
      // what is true now, with what changed said next to the button
      this.problem.set(said);
      this.look.set(true);
      void this.load();
    } else if (box === 'pay') {
      // paying online stopped working meanwhile: the page shows the ways that work now
      this.problem.set(said);
      void this.load();
    } else if (box === 'coupon') {
      // the coupon stopped, ended or was used up meanwhile: its box says so now, with the way to take it out
      this.problem.set(said);
      void this.load();
    } else if (isBox(box) && (box !== 'phone' || this.needsPhone())) {
      this.said.update((all) => ({ ...all, [box]: said }));
      this.toBox(box);
    } else {
      // the shop could not be reached, or something else: what was typed stays for the next press
      this.problem.set(said);
    }
  }

  private async readInbox(): Promise<void> {
    const placed = this.placed();
    if (!this.account.me()?.testInbox || !placed) return;
    try {
      this.texts.set((await this.account.inbox(placed.phone)).texts);
    } catch {
      this.texts.set([]);
    }
  }

  /** Counts down the hold and the wait for a new code. When the hold is over, the button to order again comes. */
  private tick(): void {
    this.now.set(Date.now());
    if (!this.browser || this.timer) return;
    this.timer = setInterval(() => {
      this.now.set(Date.now());
      if (this.over()) {
        this.stop();
        this.after(() => this.document.getElementById('again')?.focus());
      }
    }, 1000);
  }

  private stop(): void {
    clearInterval(this.timer);
    this.timer = undefined;
  }

  private toBox(box: Box | 'code'): void {
    this.after(() => pick(this.document.getElementById(`to-${box}`)));
  }

  private keep(typed: Typed): void {
    this.typed.set(typed);
    if (!this.browser) return;
    try {
      sessionStorage.setItem(KEPT, JSON.stringify({ ...typed, other: this.other(), pay: this.how() }));
    } catch {
      // a private window may keep nothing: it stays on the page
    }
  }

  private restore(): void {
    try {
      const kept: unknown = JSON.parse(sessionStorage.getItem(KEPT) ?? 'null');
      if (!kept || typeof kept !== 'object') return;
      const read = kept as Record<string, unknown>;
      const typed = { ...EMPTY };
      for (const box of BOXES) if (typeof read[box] === 'string') typed[box] = read[box];
      this.typed.set(typed);
      this.other.set(read['other'] === true);
      this.how.set(read['pay'] === 'ONLINE' ? 'ONLINE' : 'CASH');
    } catch {
      // nothing kept, or something else than this page kept there
    }
  }

  private forget(): void {
    try {
      sessionStorage.removeItem(KEPT);
    } catch {
      // nothing to forget
    }
  }

  private after(run: () => void): void {
    afterNextRender({ write: run }, { injector: this.injector });
  }
}

function isBox(name: string | undefined): name is Box {
  return BOXES.includes(name as Box);
}

function without(said: Said, box: Box | 'code'): Said {
  const rest = { ...said };
  delete rest[box];
  return rest;
}
