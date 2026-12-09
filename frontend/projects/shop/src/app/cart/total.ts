import { Component, computed, inject } from '@angular/core';
import { Router } from '@angular/router';
import { Icon, isZero, Rupees, Sentence } from 'ui';

import { Cart } from '../core/cart';
import { Shop } from '../core/shop';
import { CouponBox } from './coupon';
import { paise } from './money';
import { T, Tx } from '../words/t';

/**
 * What the cart comes to, with what its coupon takes off, paid in cash at the door, and how far it is to free
 * delivery: the things count for that before the coupon. Over the cash limit it is paid online, where the shop takes
 * money online; elsewhere, something has to come out first.
 */
@Component({
  selector: 'shop-cart-total',
  imports: [CouponBox, Icon, Rupees, T, Sentence, Tx],
  template: `
    @if (cart.page(); as page) {
      @let t = page.total;
      <div class="all" [class.saving]="cart.saving()">
        @if (cart.count()) {
          <div class="meter" [class.free]="!t.toFree">
            <p>
              @if (t.toFree) {
                {{ 'Add' | t }} <b>{{ t.toFree | rupees }}</b> {{ 'more for free delivery.' | t }}
              } @else {
                <ui-icon name="tick" /> {{ 'Delivery is free.' | t }}
              }
            </p>
            <div class="road" aria-hidden="true">
              <i class="done" [style.transform]="'scaleX(' + part() + ')'"></i>
              <ui-icon class="van" name="van" [style.left]="'calc(' + part() + ' * (100% - 24px))'" />
            </div>
          </div>
        }
        @if (cart.count() || t.coupon) {
          <shop-cart-coupon [coupon]="t.coupon" />
        }
        <dl>
          <div>
            <dt>{{ 'Items ({counted})' | t: { counted: counted() } }}</dt>
            <dd>{{ t.items | rupees }}</dd>
          </div>
          @if (t.coupon?.off; as off) {
            <div class="off">
              <dt>{{ 'Coupon {code}' | t: { code: (t.coupon?.code) } }}</dt>
              <dd>−{{ off | rupees }}</dd>
            </div>
          }
          <div>
            <dt>{{ 'Delivery' | t }}</dt>
            <dd>{{ isZero(t.delivery) ? ('Free' | t) : (t.delivery | rupees) }}</dd>
          </div>
          <div class="door">
            <dt>{{ t.overCashLimit && online() ? ('To pay online' | t) : ('To pay in cash' | t) }}</dt>
            <dd>{{ t.door | rupees }}</dd>
          </div>
        </dl>
        @if (page.arrival; as a) {
          <p class="m"><ui-t [text]="'Arrives {0} in {name} {pin}' | t: { name: page.place.name, pin: page.place.pin }"><ng-template><b>{{ a.label | tx }}</b></ng-template></ui-t></p>
        }
        @if (t.overCashLimit) {
          @if (online()) {
            <p class="m">{{ 'Cash on delivery goes up to {cashLimit}: you pay this order online.' | t: { cashLimit: (t.cashLimit | rupees) } }}</p>
          } @else {
            <p class="warn">{{ 'Cash orders go up to {cashLimit}. Please take something out to order.' | t: { cashLimit: (t.cashLimit | rupees) } }}</p>
          }
        }
        <button
          class="btn p go"
          type="button"
          [disabled]="isZero(t.items) || (t.overCashLimit && !online())"
          (click)="checkout()"
        >
          {{ 'Go to checkout' | t }}
        </button>
      </div>
    }
  `,
  styles: `
    :host {
      display: block;
    }
    .all {
      display: grid;
      gap: 12px;
    }
    .saving dl {
      animation: wait 0.6s 0.15s ease-in-out infinite alternate both;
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
      font-variant-numeric: tabular-nums;
    }
    .off dd {
      font-weight: 600;
    }
    .door {
      font-weight: 700;
      font-size: 18px;
      line-height: 28px;
    }
    .meter p {
      display: flex;
      align-items: center;
      gap: 6px;
      margin: 0 0 8px;
    }
    .road {
      position: relative;
      height: 24px;
    }
    .road::before,
    .done {
      content: '';
      position: absolute;
      left: 0;
      right: 0;
      top: 18px;
      height: 4px;
      border-radius: 2px;
      background: var(--line);
    }
    .done {
      background: var(--acc);
      transform-origin: left;
      transition: transform var(--t-move) var(--ease);
    }
    .van {
      position: absolute;
      top: -2px;
      width: 24px;
      height: 20px;
      transition: left var(--t-move) var(--ease);
    }
    .free .van {
      animation: pop var(--t-chip) var(--ease);
    }
    .warn {
      color: var(--sig);
      font-weight: 600;
    }
    p {
      margin: 0;
    }
    .go {
      width: 100%;
    }
  `,
})
export class Total {
  protected readonly cart = inject(Cart);
  private readonly router = inject(Router);
  private readonly shop = inject(Shop);
  protected readonly isZero = isZero;

  /** Whether the shop takes money online just now. */
  protected readonly online = computed(() => !!this.shop.info()?.online);

  /** How many things the amount is for: a thing that sold out stays in the cart, but is not paid for. */
  protected readonly counted = computed(() =>
    this.cart
      .lines()
      .reduce((n, l) => n + (l.stand === 'OK' ? l.quantity : l.stand === 'FEW' ? Math.min(l.quantity, l.left ?? 0) : 0), 0),
  );

  /** How much of the way to free delivery is behind: 0 for nothing, 1 for free. */
  protected readonly part = computed(() => {
    const t = this.cart.page()?.total;
    if (!t?.toFree) return 1;
    const free = paise(t.freeFrom);
    return free ? Math.min(1, Math.max(0, 1 - paise(t.toFree) / free)) : 1;
  });

  /** From the drawer or the cart page to the checkout. */
  protected checkout(): void {
    this.cart.open.set(false);
    void this.router.navigateByUrl('/checkout');
  }
}
