import { Component, computed, inject, input, signal } from '@angular/core';
import { Icon, Messages } from 'ui';

import { Account } from '../core/account';
import { Alerts, stopped, why } from '../core/alerts';
import { T } from '../words/t';

/**
 * "Tell me when it is back", for one kind of a product that is sold out: on the product page, in the cart and in the
 * wishlist. Once the alert waits it says so, with "Stop" beside it.
 */
@Component({
  selector: 'shop-tell-me',
  imports: [Icon, T],
  template: `
    @if (waits()) {
      <span class="said"><ui-icon name="tick" />{{ 'We will tell you once' | t }}</span>
      <button class="lk" type="button" [disabled]="busy()" (click)="stop()">
        {{ 'Stop' | t }}
      </button>
    } @else {
      <button class="btn" type="button" [class.p]="main()" [class.s]="!main()" (click)="open()">
        {{ 'Tell me when it is back' | t }}
      </button>
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0 16px;
    }
    .btn.p {
      flex: 1;
    }
    .said {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      min-height: var(--tap);
      font-weight: 500;
    }
    .lk {
      /* a short word, still big enough to press */
      min-width: var(--tap);
      justify-content: center;
    }
  `,
})
export class TellMe {
  readonly variant = input.required<number>();

  /** As people say it, such as "Everyday shoes, Green, size 6". */
  readonly name = input.required<string>();

  /** The main thing to press on the screen, as on a product page in place of "Add to cart". */
  readonly main = input(false);

  private readonly alerts = inject(Alerts);
  private readonly account = inject(Account);
  private readonly messages = inject(Messages);

  protected readonly waits = computed(() => this.alerts.waits(this.variant()));
  protected readonly busy = signal(false);

  protected open(): void {
    this.alerts.open({ variant: this.variant(), name: this.name() });
  }

  protected async stop(): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    try {
      await this.alerts.stop(this.variant());
      this.messages.say(stopped(this.account.me()?.email));
    } catch (e) {
      this.messages.say(why(e));
    } finally {
      this.busy.set(false);
    }
  }
}
