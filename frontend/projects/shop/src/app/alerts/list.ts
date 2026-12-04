import { Component, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { type AlertRow, Messages } from 'ui';

import { Account } from '../core/account';
import { Alerts, stopped, why } from '../core/alerts';

/** On the account page: the texts the shopper asked for that have not gone yet, each with "Stop". An account with an
 * email address gets an email with each text. */
@Component({
  selector: 'shop-alert-list',
  imports: [RouterLink],
  template: `
    @if (alerts.rows().length) {
      <section class="panel" aria-labelledby="texts" animate.enter="rise">
        <h2 id="texts" class="h">Texts you asked for</h2>
        <p class="m">
          {{ account.me()?.email ? 'One text and one email' : 'One text' }} for each, as soon as it can be bought again.
        </p>
        <ul>
          @for (row of alerts.rows(); track row.variant) {
            <li animate.leave="going">
              <a [routerLink]="['/p', row.slug]" [queryParams]="kind(row)">
                <span class="t">{{ row.name }}<span class="unseen">,</span></span>
                <span class="m">{{ row.colour }}@if (row.colour && row.size) {<!---->, }@if (row.size) {<!---->size {{ row.size }}}</span>
              </a>
              <button class="lk" type="button" [disabled]="stopping() === row.variant" (click)="stop(row)">Stop</button>
              @if (!row.onSale) {
                <p class="m note">Not sold at the moment. If it comes back, we tell you.</p>
              }
            </li>
          }
        </ul>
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
  protected readonly account = inject(Account);
  private readonly messages = inject(Messages);

  /** The alert being stopped, so that its "Stop" is not pressed twice. */
  protected readonly stopping = signal<number | null>(null);

  protected kind(row: AlertRow): Record<string, string> {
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
}
