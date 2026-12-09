import { Component, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { type AlertRow, Messages, type PriceAlertRow, rupees } from 'ui';

import { Account } from '../core/account';
import { Alerts, stopped, why } from '../core/alerts';
import { PriceAlerts } from '../core/price-alerts';
import { T, injectWords } from '../words/t';

/** On the account page: the texts the shopper asked for that have not gone yet, when a thing is back and when its price
 * comes down, each with "Stop". An account with an email address gets an email with each text. */
@Component({
  selector: 'shop-alert-list',
  imports: [RouterLink, T],
  template: `
    @let by = account.me()?.email ? ('One text and one email' | t) : ('One text' | t);
    @if (alerts.rows().length || prices.rows().length) {
      <section class="panel" aria-labelledby="texts" animate.enter="rise">
        <h2 id="texts" class="h">{{ 'Texts you asked for' | t }}</h2>
        @if (alerts.rows().length) {
          @if (prices.rows().length) {
            <h3 class="l">{{ 'When it is back' | t }}</h3>
          }
          <p class="m">{{ '{by} for each, as soon as it can be bought again.' | t: { by } }}</p>
          <ul>
            @for (row of alerts.rows(); track row.variant) {
              <li animate.leave="going">
                <a [routerLink]="['/p', row.slug]" [queryParams]="kind(row)">
                  <span class="t">{{ row.name }}<span class="unseen">,</span></span>
                  <span class="m">{{ kindName(row) }}</span>
                </a>
                <button class="lk" type="button" [disabled]="stopping() === row.variant" (click)="stop(row)">
                  {{ 'Stop' | t }}
                </button>
                @if (!row.onSale) {
                  <p class="m note">{{ 'Not sold at the moment. If it comes back, we tell you.' | t }}</p>
                }
              </li>
            }
          </ul>
        }
        @if (prices.rows().length) {
          <h3 class="l">{{ 'When the price comes down' | t }}</h3>
          <p class="m">{{ '{by} for each, once it costs your price or less, without delivery.' | t: { by } }}</p>
          <ul>
            @for (row of prices.rows(); track row.variant) {
              <li animate.leave="going">
                <a [routerLink]="['/p', row.slug]" [queryParams]="kind(row)">
                  <span class="t">{{ row.name }}<span class="unseen">,</span></span>
                  <span class="m">{{ kindName(row) }}</span>
                  <span class="m"><span class="unseen">, </span>{{ asked(row) }}</span>
                </a>
                <button class="lk" type="button" [disabled]="stoppingPrice() === row.variant" (click)="stopPrice(row)">
                  {{ 'Stop' | t }}
                </button>
                @if (!row.onSale) {
                  <p class="m note">{{ 'Not sold at the moment. If it comes back at your price, we tell you.' | t }}</p>
                }
              </li>
            }
          </ul>
        }
      </section>
    }
  `,
  styles: `
    :host {
      display: block;
    }
    .h {
      margin: 0 0 4px;
    }
    h3 {
      margin: 16px 0 2px;
    }
    ul {
      list-style: none;
      margin: 12px 0 0;
      padding: 0;
    }
    li {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 0 16px;
      padding: 8px 0;
      border-top: 1px solid var(--line);
      overflow: hidden;
    }
    a {
      display: grid;
      align-content: center;
      min-height: var(--tap);
      text-decoration: none;
    }
    .t {
      font-weight: 500;
    }
    .lk {
      /* a short word, still big enough to press */
      min-width: var(--tap);
      justify-content: center;
    }
    .note {
      flex-basis: 100%;
      margin: 0;
      font-size: 13px;
    }
    .rise {
      animation: rise var(--t-move) var(--ease);
    }
    .going {
      animation: going var(--t-move) var(--ease) forwards;
    }
    @keyframes going {
      from {
        max-height: 120px;
      }
      to {
        max-height: 0;
        padding-block: 0;
        opacity: 0;
      }
    }
  `,
})
export class AlertList {
  protected readonly alerts = inject(Alerts);
  protected readonly prices = inject(PriceAlerts);
  protected readonly account = inject(Account);
  private readonly messages = inject(Messages);

  /** The alert being stopped, so that its "Stop" is not pressed twice. */
  protected readonly stopping = signal<number | null>(null);

  /** The price alert being stopped. */
  protected readonly stoppingPrice = signal<number | null>(null);

  /** The shop's words. */
  private readonly words = injectWords();

  /** "Green, size 6": the colour and size of a kind, as people say them. */
  protected kindName(row: { colour: string; size: string }): string {
    return [row.colour, row.size && this.words.t('size {size}', { size: row.size })].filter(Boolean).join(', ');
  }

  /** "₹599 or less, now ₹649". */
  protected asked(row: PriceAlertRow): string {
    const atMost = rupees(row.atMost);
    return row.now ? this.words.t('{atMost} or less, now {now}', { atMost, now: rupees(row.now) }) : this.words.t('{atMost} or less', { atMost });
  }

  protected kind(row: { colour: string; size: string }): Record<string, string> {
    return Object.fromEntries(Object.entries({ colour: row.colour, size: row.size }).filter(([, v]) => v));
  }

  protected async stop(row: AlertRow): Promise<void> {
    if (this.stopping() !== null) return;
    this.stopping.set(row.variant);
    try {
      await this.alerts.stop(row.variant);
      this.messages.say(stopped(this.account.me()?.email));
    } catch (e) {
      this.messages.say(why(e));
    } finally {
      this.stopping.set(null);
    }
  }

  protected async stopPrice(row: PriceAlertRow): Promise<void> {
    if (this.stoppingPrice() !== null) return;
    this.stoppingPrice.set(row.variant);
    try {
      await this.prices.stop(row.variant);
      this.messages.say(stopped(this.account.me()?.email));
    } catch (e) {
      this.messages.say(why(e));
    } finally {
      this.stoppingPrice.set(null);
    }
  }
}
