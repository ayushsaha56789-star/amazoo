import { Component, DOCUMENT, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Icon, Messages } from 'ui';

import { Account } from '../core/account';
import { Refused } from '../core/api';
import { T, Tx, injectWords } from '../words/t';

/** How long the browser may take to save the file before its copy in the page is let go. */
const SAVING = 60_000;

/**
 * On the account page: what the shop keeps about the shopper. They can download a copy of it as a file, and delete their
 * account on a page of its own, as the privacy page promises.
 */
@Component({
  selector: 'shop-data',
  imports: [RouterLink, Icon, T, Tx],
  template: `
    <section class="panel" aria-labelledby="data-h" animate.enter="rise">
      <h2 class="h" id="data-h">{{ 'What we keep about you' | t }}</h2>
      <p class="m small">
        {{ 'Your account, orders, complaints, alerts, wishlist and cart, and the texts we sent you this week, in one file.' | t }}
      </p>
      <button class="btn" type="button" [disabled]="busy()" (click)="download()">
        <ui-icon name="download" />{{ 'Download a copy' | t }}
      </button>
      <p class="err" role="status">{{ error() | tx }}</p>
      <a class="lk" routerLink="/account/delete">{{ 'Delete your account' | t }}</a>
    </section>
  `,
  styles: `
    .panel {
      width: min(100%, 440px);
      display: flex;
      flex-direction: column;
      align-items: flex-start;
    }
    .panel > * + * {
      margin-top: 12px;
    }
    /* an empty message takes no room, but is there, so that what comes into it is read out */
    .panel > .err:empty {
      margin-top: 0;
    }
    .small {
      font-size: 14px;
      line-height: 20px;
    }
    .rise {
      animation: rise var(--t-move) var(--ease);
    }
  `,
})
export class DataBox {
  private readonly words = injectWords();

  private readonly account = inject(Account);
  private readonly messages = inject(Messages);
  private readonly document = inject(DOCUMENT);

  protected readonly busy = signal(false);
  protected readonly error = signal('');

  /** Asks for the file, and has the browser save it under the name the shop gave it. */
  protected async download(): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    try {
      const { name, file } = await this.account.yourData();
      const link = this.document.createElement('a');
      link.href = URL.createObjectURL(file);
      link.download = name;
      link.click();
      setTimeout(() => URL.revokeObjectURL(link.href), SAVING);
      this.messages.say(this.words.t('Your copy is downloading.'));
    } catch (e) {
      this.error.set(e instanceof Refused ? e.message : this.words.t('That did not work. Please try again.'));
    } finally {
      this.busy.set(false);
    }
  }
}
