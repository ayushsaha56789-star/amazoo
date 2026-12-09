import {
  afterRenderEffect,
  Component,
  computed,
  effect,
  inject,
  linkedSignal,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { NavigationEnd, NavigationStart, Router } from '@angular/router';
import { type AlertOffer, Icon, Messages, Sheet } from 'ui';

import { Account } from '../core/account';
import { Alerts, type Asking, stopped, why } from '../core/alerts';
import { Refused } from '../core/api';
import { T, Tx, injectWords } from '../words/t';

/** A guest who went to sign in comes back to the words when that was soon: a code works 10 minutes. */
const SOON = 15 * 60_000;

/** A web address without what follows "?" or "#": the same page, whatever was chosen on it. */
const page = (url: string) => url.split(/[?#]/)[0];

/**
 * "Tell me when it is back": the words a shopper agrees to before an alert waits, the very words the server keeps with
 * it. The text goes to the number of the account, so a guest signs in first and then comes back here, to the words; an
 * account with an email address gets the same by email.
 */
@Component({
  selector: 'shop-alert-sheet',
  imports: [Sheet, Icon, T, Tx],
  template: `
    @let me = account.me();
    <ui-sheet #sheet [name]="'Tell me when it is back' | t" (closed)="alerts.asking.set(null)">
      @if (shown(); as thing) {
        <p class="for">{{ thing.name | tx }}</p>
        @if (!me) {
          <p class="m wait">{{ 'One moment…' | t }}</p>
        } @else if (!me.phone) {
          <p>
            {{ 'We send one text to the phone you sign in with, as soon as it can be bought again, and the same by email if your account has an email address. Nothing else.' | t }}
          </p>
          <p class="m">{{ 'To sign in, we text you a code. There is no password.' | t }}</p>
        } @else if (offer(); as o) {
          @if (o.waiting) {
            <p class="said"><ui-icon name="tick" />{{ 'We will tell you once.' | t }}</p>
            <p class="m">
              {{ me.email ? ('One text and one email, as soon as it can be bought again. You can stop it here or in your account.' | t) : ('One text, as soon as it can be bought again. You can stop it here or in your account.' | t) }}
            </p>
          } @else {
            <p class="m">{{ 'Please read what you agree to:' | t }}</p>
            <blockquote class="words">{{ o.words }}</blockquote>
            <p class="m">{{ 'You can stop it any time, here or in your account.' | t }}</p>
          }
        } @else if (trouble()) {
          <p class="trouble">{{ trouble() | tx }}</p>
        } @else {
          <p class="m wait">{{ 'One moment…' | t }}</p>
        }
      }
      <div class="acts" foot>
        @if (shown(); as thing) {
          @if (me && !me.phone) {
            <button class="btn p" type="button" (click)="signIn(thing)">{{ 'Sign in with your phone' | t }}</button>
            <button class="lk" type="button" (click)="close()">{{ 'No, thank you' | t }}</button>
          } @else if (offer(); as o) {
            @if (o.waiting) {
              <button class="btn" type="button" [disabled]="busy()" (click)="stop(o)">{{ 'Stop' | t }}</button>
              <button class="lk" type="button" (click)="close()">{{ 'Keep it' | t }}</button>
            } @else {
              <button class="btn p" type="button" [disabled]="busy()" (click)="yes(o)">
                {{ me?.email ? ('Yes, tell me once' | t) : ('Yes, text me once' | t) }}
              </button>
              <button class="lk" type="button" (click)="close()">{{ 'No, thank you' | t }}</button>
            }
          } @else if (trouble()) {
            <button class="btn" type="button" (click)="close()">{{ 'Close' | t }}</button>
          }
          <p class="err" role="status">{{ error() | tx }}</p>
        }
      </div>
    </ui-sheet>
  `,
  styles: `
    .for {
      margin: 16px 0 12px;
      font-weight: 500;
    }
    .said {
      display: flex;
      align-items: center;
      gap: 8px;
      font-weight: 600;
    }
    .words {
      margin: 8px 0 12px;
      padding: 12px 16px;
      border: 1px solid var(--line);
      border-radius: var(--radius);
      background: var(--s1);
    }
    .trouble {
      padding-bottom: 12px;
      font-weight: 500;
    }
    .wait {
      padding: 8px 0 24px;
      animation: wait 0.6s 0.3s ease-in-out infinite alternate both;
    }
    .acts {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 8px 20px;
    }
    .err {
      flex-basis: 100%;
      margin: 0;
    }
  `,
})
export class AlertSheet {
  private readonly words = injectWords();

  protected readonly alerts = inject(Alerts);
  protected readonly account = inject(Account);
  private readonly messages = inject(Messages);
  private readonly router = inject(Router);
  private readonly sheet = viewChild.required(Sheet);

  /** The thing asked about, kept while the sheet slides away so it does not empty itself on the way out. */
  protected readonly shown = linkedSignal<Asking | null, Asking | null>({
    source: this.alerts.asking,
    computation: (now, before) => now ?? before?.value ?? null,
  });

  /** The words to agree to, from the server, and whether the alert waits already. */
  protected readonly offer = signal<AlertOffer | null>(null);

  /** Why there are no words to agree to, such as "Good news: this can be bought now." */
  protected readonly trouble = signal('');

  /** Why "Yes" or "Stop" did not work. */
  protected readonly error = signal('');

  protected readonly busy = signal(false);

  /** The number of the account, '' for a guest, null until the server has said. */
  private readonly phone = computed(() => {
    const me = this.account.me();
    return me ? (me.phone ?? '') : null;
  });

  /** A guest went to sign in for this thing, from this page. */
  private pending: { thing: Asking; from: string; at: number } | null = null;

  /** Counts the questions for words, so that an answer that was overtaken changes nothing. */
  private turn = 0;

  constructor() {
    afterRenderEffect(() => (this.alerts.asking() ? this.sheet().open() : this.sheet().close()));
    // the words come anew each time it opens, and when someone signs in or out meanwhile
    effect(() => {
      this.alerts.asking();
      this.phone();
      untracked(() => void this.load());
    });
    this.router.events.subscribe((e) => {
      if (e instanceof NavigationStart) this.alerts.asking.set(null);
      else if (e instanceof NavigationEnd) this.cameBack(e.urlAfterRedirects);
    });
  }

  protected close(): void {
    // the sheet goes first, so that a message that follows shows on the page, once
    this.sheet().close();
    this.alerts.asking.set(null);
  }

  /** The sign-in page goes back where it came from, and the sheet opens there again, with the words. */
  protected signIn(thing: Asking): void {
    this.pending = { thing, from: page(this.router.url), at: Date.now() };
    this.close();
    void this.router.navigateByUrl('/account');
  }

  protected async yes(offer: AlertOffer): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    try {
      await this.alerts.want(offer.variant, offer.words);
      this.close();
      const said = this.account.me()?.email
        ? this.words.t('We will text and email you once when it is back.')
        : this.words.t('We will text you once when it is back.');
      this.messages.say(said, {
        label: this.words.t('Undo'),
        run: () => void this.alerts.stop(offer.variant).catch((e) => this.messages.say(why(e))),
      });
    } catch (e) {
      if (e instanceof Refused && e.status === 422) {
        // the words changed, or it can be bought now: what there is to agree to is read again
        await this.load();
        if (this.offer()) this.error.set(e.message);
      } else {
        this.error.set(why(e));
      }
    } finally {
      this.busy.set(false);
    }
  }

  protected async stop(offer: AlertOffer): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    try {
      await this.alerts.stop(offer.variant);
      this.close();
      this.messages.say(stopped(this.account.me()?.email));
    } catch (e) {
      this.error.set(why(e));
    } finally {
      this.busy.set(false);
    }
  }

  private async load(): Promise<void> {
    const turn = ++this.turn;
    const thing = this.alerts.asking();
    const phone = this.phone();
    // while it slides away it keeps what it showed
    if (!thing) return;
    this.offer.set(null);
    this.trouble.set('');
    this.error.set('');
    if (!phone) return;
    try {
      const offer = await this.alerts.offer(thing.variant);
      if (turn === this.turn) this.offer.set(offer);
    } catch (e) {
      if (turn === this.turn) this.trouble.set(why(e));
    }
  }

  /** Signed in and back on the page where the guest was, soon after: the sheet opens again, now with the words. */
  private cameBack(url: string): void {
    const pending = this.pending;
    // still a guest: the sign-in may come yet
    if (!pending || !this.phone()) return;
    this.pending = null;
    if (page(url) === pending.from && Date.now() - pending.at < SOON) this.alerts.open(pending.thing);
  }
}
