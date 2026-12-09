import { isPlatformBrowser } from '@angular/common';
import { Component, effect, inject, PLATFORM_ID, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Icon, type OrderPage, Photo, Rupees, type Shopper, Sentence } from 'ui';

import { Account } from '../core/account';
import { Refused } from '../core/api';
import { Orders } from '../core/orders';
import { arrives, placedOn, things } from './when';
import { T, Tx, injectWords } from '../words/t';

/** How many photos a card shows; the rest are a number. */
const PHOTOS = 4;

/**
 * "Your orders", newest first: those of the account on every device, or else those placed on this browser. Each card
 * is a link to the order. Only the browser asks: the page from the server waits for it.
 */
@Component({
  selector: 'shop-orders',
  imports: [RouterLink, Icon, Photo, Rupees, T, Sentence, Tx],
  template: `
    <div class="in page">
      <h1 class="d" tabindex="-1">{{ 'Your orders' | t }}</h1>
      @let list = orders();
      @if (!list) {
        @if (failed(); as f) {
          <div class="panel lone" animate.enter="rise">
            <p class="err" role="status">{{ f | tx }}</p>
            <button class="btn" type="button" (click)="load()">{{ 'Try again' | t }}</button>
          </div>
        } @else {
          <p class="m wait">{{ 'One moment…' | t }}</p>
        }
      } @else if (!list.length) {
        <div class="panel lone" animate.enter="rise">
          <span class="mark" aria-hidden="true"><ui-icon name="box" /></span>
          <p class="h">{{ 'No orders yet.' | t }}</p>
          <p class="m">{{ 'What you order shows here, with the day it arrives.' | t }}</p>
          @if (!account.signedIn()) {
            <p class="m">
              <ui-t [text]="'Ordered on another phone or computer, or long ago? {0} with the same number to see it here.' | t"><ng-template><a class="lk" routerLink="/account">{{ 'Sign in' | t }}</a></ng-template></ui-t>
            </p>
          }
          <a class="btn p" routerLink="/">{{ 'Go to the shop' | t }}</a>
        </div>
      } @else {
        @if (!account.signedIn()) {
          <p class="m hint" animate.enter="rise">
            <ui-t [text]="'These are the orders placed on this browser. Each one stays here until 30 days after it was delivered or cancelled. {0} to see all of them, on every device.' | t"><ng-template><a class="lk" routerLink="/account">{{ 'Sign in' | t }}</a></ng-template></ui-t>
          </p>
        }
        <ol class="cards">
          @for (o of list; track o.number) {
            <li class="panel card" animate.enter="rise" [style.animation-delay.ms]="$index < 8 ? $index * 40 : 0">
              <div class="top">
                <h2 class="h">
                  <a class="go" [routerLink]="['/orders', o.number]">
                    <ui-t [text]="'Order {0}' | t"><ng-template><span class="number">{{ o.number }}</span></ng-template></ui-t>
                  </a>
                </h2>
                <b class="money">{{ o.total.door | rupees }}</b>
              </div>
              <p class="m small">{{ 'Placed {placedOn} · {things}' | t: { placedOn: placedOn(o.placedAt), things: (things(o.lines) | tx) } }}</p>
              <div class="pics" aria-hidden="true">
                @for (l of o.lines.slice(0, PHOTOS); track $index) {
                  <span class="pic">
                    @if (l.picture; as p) {
                      <ui-photo [picture]="p" sizes="56px" [quiet]="true" />
                    }
                  </span>
                }
                @if (o.lines.length > PHOTOS) {
                  <span class="pic more">+{{ o.lines.length - PHOTOS }}</span>
                }
              </div>
              <p class="when">
                @switch (o.status) {
                  @case ('DELIVERED') {
                    <ui-icon name="tick" />
                    <span>{{ 'Delivered' | t }}</span>
                  }
                  @case ('CANCELLED') {
                    <span>{{ 'Cancelled: nothing to pay' | t }}</span>
                  }
                  @case ('RETURNING') {
                    <span>{{ 'Not delivered: nothing to pay' | t }}</span>
                  }
                  @case ('BACK') {
                    <span>{{ 'Not delivered: nothing to pay' | t }}</span>
                  }
                  @default {
                    <ui-icon name="van" />
                    <span><ui-t [text]="arrives(o.arrival.date) === 'Arrives' ? ('Arrives {0}' | t) : ('Due {0}' | t)"><ng-template><b>{{ o.arrival.label | tx }}</b></ng-template></ui-t></span>
                  }
                }
              </p>
            </li>
          }
        </ol>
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
    p {
      margin: 0;
    }
    .lone {
      display: grid;
      gap: 12px;
      justify-items: start;
      width: min(100%, 480px);
    }
    .mark {
      width: 48px;
      height: 48px;
      border-radius: 50%;
      background: var(--s1);
      display: grid;
      place-items: center;
    }
    .mark ui-icon {
      width: 24px;
      height: 24px;
    }
    .cards {
      list-style: none;
      margin: 0;
      padding: 0;
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 340px), 1fr));
      gap: 16px;
    }
    .card {
      position: relative;
      display: grid;
      gap: 10px;
      align-content: start;
      transition: border-color var(--t-fade) ease-out;
    }
    .card:has(.go:focus-visible) {
      outline: 2px solid var(--acc);
      outline-offset: 2px;
    }
    .top {
      display: flex;
      justify-content: space-between;
      align-items: baseline;
      gap: 12px;
    }
    .top .h {
      margin: 0;
      font-size: 17px;
      line-height: 24px;
    }
    .go {
      /* 44 pixels high by itself as well, without moving the line it is on */
      display: inline-block;
      padding-block: 10px;
      margin-block: -10px;
      text-decoration: none;
    }
    .go:focus-visible {
      outline: 0;
    }
    /* the whole card is the link: the number is what a screen reader says */
    .go::after {
      content: '';
      position: absolute;
      inset: 0;
      border-radius: var(--radius);
    }
    .number,
    .money {
      font-variant-numeric: tabular-nums;
    }
    .number {
      letter-spacing: 0.02em;
    }
    .money {
      font-size: 18px;
      white-space: nowrap;
    }
    .pics {
      display: flex;
      gap: 8px;
    }
    .pic {
      display: block;
      width: 56px;
      aspect-ratio: 1;
      border-radius: var(--radius);
      overflow: hidden;
      background: var(--s3);
    }
    .more {
      display: grid;
      place-items: center;
      font-weight: 600;
      color: var(--mut);
    }
    .when {
      display: flex;
      align-items: center;
      gap: 8px;
    }
    .when ui-icon {
      width: 20px;
      height: 20px;
      flex: none;
    }
    .small {
      font-size: 14px;
      line-height: 20px;
    }
    .rise {
      animation: rise var(--t-move) var(--ease) both;
    }
    .wait {
      animation: wait 0.6s 0.3s ease-in-out infinite alternate both;
    }
    @media (hover: hover) {
      .card:hover {
        border-color: var(--bold);
      }
    }
  `,
})
export class OrdersScreen {
  private readonly words = injectWords();

  protected readonly account = inject(Account);
  private readonly shop = inject(Orders);

  /** Null until the server has said. */
  protected readonly orders = signal<OrderPage[] | null>(null);
  protected readonly failed = signal('');

  protected readonly PHOTOS = PHOTOS;
  protected readonly placedOn = placedOn;
  protected readonly arrives = arrives;
  protected readonly things = things;

  /** Each load is its own: an answer to an older question does not overwrite a newer one. */
  private asked = 0;

  constructor() {
    if (!isPlatformBrowser(inject(PLATFORM_ID))) return;
    void this.load();
    // the browser asks who it is when the tab is seen again, or when another tab signs in or out: the list follows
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
      const list = await this.shop.mine();
      if (mine === this.asked) this.orders.set(list);
    } catch (e) {
      if (mine !== this.asked) return;
      // a list that was there stays; only a page with none says what went wrong
      if (!this.orders()) this.failed.set(e instanceof Refused ? e.message : this.words.t('That did not work. Please try again.'));
    }
  }
}
