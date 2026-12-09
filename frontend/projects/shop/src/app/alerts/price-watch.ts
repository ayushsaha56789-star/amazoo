import { Component, computed, inject, input, output, signal } from '@angular/core';
import { Icon, Messages, Rupees, Sentence } from 'ui';

import { Account } from '../core/account';
import { stopped, why } from '../core/alerts';
import { PriceAlerts } from '../core/price-alerts';
import { T } from '../words/t';

/**
 * "Tell me when the price comes down", under the prices of the last 30 days on a product page. Once a price alert waits
 * it says for which price, with "Change" and "Stop" beside it. A screen reader says what they change and stop, as the
 * page has another "Change", for the PIN code, and may have another "Stop", for "Tell me when it is back".
 */
@Component({
  selector: 'shop-price-watch',
  imports: [Icon, Rupees, T, Sentence],
  template: `
    @if (row(); as r) {
      <span class="said"><ui-icon name="tick" />{{ 'We tell you once when it costs {atMost} or less' | t: { atMost: (r.atMost | rupees) } }}</span>
      <span class="also">
        <button class="lk" type="button" (click)="open()"><ui-t [text]="'Change{0}' | t"><ng-template><span class="unseen"> {{ 'the price' | t }}</span></ng-template></ui-t></button>
        <button class="lk" type="button" [disabled]="busy()" (click)="stop()">
          <ui-t [text]="'Stop{0}' | t"><ng-template><span class="unseen"> {{ 'the price alert' | t }}</span></ng-template></ui-t>
        </button>
      </span>
    } @else {
      <button class="lk" type="button" (click)="open()">{{ 'Tell me when the price comes down' | t }}</button>
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0 16px;
      margin-top: 8px;
    }
    .said {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      min-height: var(--tap);
      font-weight: 500;
    }
    .also {
      display: inline-flex;
      gap: 16px;
    }
    .lk {
      /* a short word, still big enough to press */
      min-width: var(--tap);
      min-height: var(--tap);
      justify-content: center;
    }
  `,
})
export class PriceWatch {
  /** The kind on the page, or null while a size is still to be chosen. */
  readonly variant = input.required<number | null>();

  /** As people say it, such as "Everyday shoes, Green, size 6". */
  readonly name = input.required<string>();

  /** What it costs now, without delivery, such as "649.00". */
  readonly price = input.required<string>();

  /** Pressed while a size is still to be chosen. */
  readonly ask = output();

  private readonly prices = inject(PriceAlerts);
  private readonly account = inject(Account);
  private readonly messages = inject(Messages);

  protected readonly row = computed(() => {
    const variant = this.variant();
    return variant === null ? undefined : this.prices.waiting(variant);
  });

  protected readonly busy = signal(false);

  protected open(): void {
    const variant = this.variant();
    if (variant === null) this.ask.emit();
    else this.prices.open({ variant, name: this.name(), price: this.price() });
  }

  protected async stop(): Promise<void> {
    const row = this.row();
    if (this.busy() || !row) return;
    this.busy.set(true);
    try {
      await this.prices.stop(row.variant);
      this.messages.say(stopped(this.account.me()?.email));
    } catch (e) {
      this.messages.say(why(e));
    } finally {
      this.busy.set(false);
    }
  }
}
