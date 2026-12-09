import {
  afterRenderEffect,
  Component,
  computed,
  effect,
  type ElementRef,
  inject,
  linkedSignal,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { NavigationEnd, NavigationStart, Router } from '@angular/router';
import { Icon, Messages, type PriceAlertOffer, rupees, Rupees, Sheet } from 'ui';

import { Account } from '../core/account';
import { why } from '../core/alerts';
import { Wrong } from '../core/orders';
import { PriceAlerts, type PriceAsking, suggested, wholeRupees } from '../core/price-alerts';
import { pick } from '../core/typed';
import { T, Tx, injectWords, w } from '../words/t';

/** A guest who went to sign in comes back to the sheet when that was soon: a code works 10 minutes. */
const SOON = 15 * 60_000;

/** The words for a price that is being typed come after this pause, not at each key. */
const PAUSE = 400;

/** As the server says it. */
const WHOLE_RUPEES = w('Please say a price in whole rupees, such as 499.');

/** A web address without what follows "?" or "#": the same page, whatever was chosen on it. */
const page = (url: string) => url.split(/[?#]/)[0];

/**
 * "Tell me when the price comes down": the shopper says what they would pay, in whole rupees and without delivery, and
 * reads the very words the server keeps with the price alert before it waits. The text goes to the number of the
 * account, so a guest signs in first and then comes back here; an account with an email address gets the same by email.
 */
@Component({
  selector: 'shop-price-sheet',
  imports: [Sheet, Icon, Rupees, T, Tx],
  template: `
    @let me = account.me();
    <ui-sheet #sheet [name]="'Tell me when the price comes down' | t" (closed)="prices.asking.set(null)">
      @if (shown(); as thing) {
        <p class="for">{{ thing.name | tx }}</p>
        <p class="m now">{{ 'It costs {price} now, without delivery.' | t: { price: (thing.price | rupees) } }}</p>
        @if (!me) {
          <p class="m wait">{{ 'One moment…' | t }}</p>
        } @else if (!me.phone) {
          <p>
            {{ 'We send one text to the phone you sign in with, once, when it costs your price or less, and the same by email if your account has an email address. Nothing else.' | t }}
          </p>
          <p class="m">{{ 'To sign in, we text you a code. There is no password.' | t }}</p>
        } @else if (trouble()) {
          <p class="trouble">{{ trouble() | tx }}</p>
        } @else {
          @if (before(); as b) {
            <p class="said"><ui-icon name="tick" />{{ 'We tell you once when it costs {atMost} or less.' | t: { atMost: (b.atMost | rupees) } }}</p>
          }
          <div class="field">
            <label class="l" for="price-at-most">{{ label() }}</label>
            <div class="box">
              <span class="sign" aria-hidden="true">₹</span>
              <input
                #box
                id="price-at-most"
                class="field-in"
                inputmode="numeric"
                autocomplete="off"
                maxlength="12"
                [value]="amount()"
                (input)="typed(box.value)"
                (keydown.enter)="yes()"
                [attr.aria-invalid]="wrong() ? true : null"
                aria-describedby="price-at-most-hint price-at-most-error"
              />
            </div>
            <p class="m hint" id="price-at-most-hint">{{ 'We tell you when it costs this or less, without delivery.' | t }}</p>
            <p class="err" id="price-at-most-error" role="status">{{ wrong() | tx }}</p>
          </div>
          <div aria-live="polite">
            @if (offer(); as o) {
              <p class="m">{{ 'Please read what you agree to:' | t }}</p>
              <blockquote class="words">{{ o.words }}</blockquote>
              <p class="m">{{ 'You can stop it any time, on its page or in your account.' | t }}</p>
            } @else if (loading()) {
              <p class="m wait">{{ 'One moment…' | t }}</p>
            }
          </div>
        }
      }
      <div class="acts" foot>
        @if (shown(); as thing) {
          @if (me && !me.phone) {
            <button class="btn p" type="button" (click)="signIn(thing)">{{ 'Sign in with your phone' | t }}</button>
            <button class="lk" type="button" (click)="close()">{{ 'No, thank you' | t }}</button>
          } @else if (me && trouble()) {
            <button class="btn" type="button" (click)="close()">{{ 'Close' | t }}</button>
          } @else if (me) {
            <button class="btn p" type="button" [disabled]="busy() || !offer()" (click)="yes()">
              {{ me.email ? ('Yes, tell me once' | t) : ('Yes, text me once' | t) }}
            </button>
            <button class="lk" type="button" (click)="close()">{{ 'No, thank you' | t }}</button>
          }
          <p class="err" role="status">{{ error() | tx }}</p>
        }
      </div>
    </ui-sheet>
  `,
  styles: `
    .for {
      margin: 16px 0 4px;
      font-weight: 500;
    }
    .now {
      margin: 0 0 12px;
    }
    .said {
      display: flex;
      align-items: center;
      gap: 8px;
      margin: 0 0 12px;
      font-weight: 600;
    }
    .field {
      display: grid;
      gap: 6px;
    }
    .box {
      position: relative;
      max-width: 220px;
    }
    .sign {
      position: absolute;
      inset: 0 auto 0 14px;
      display: grid;
      place-items: center;
      font-size: 16px;
      pointer-events: none;
    }
    .box .field-in {
      padding-left: 32px;
      font-variant-numeric: tabular-nums;
    }
    .hint,
    .field .err {
      margin: 0;
      font-size: 14px;
      line-height: 20px;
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
    .acts > .err {
      flex-basis: 100%;
      margin: 0;
    }
  `,
})
export class PriceSheet {
  protected readonly prices = inject(PriceAlerts);
  protected readonly account = inject(Account);
  private readonly messages = inject(Messages);
  private readonly router = inject(Router);
  /** The shop's words: "words" are the ones to agree to here. */
  private readonly wording = injectWords();
  private readonly sheet = viewChild.required(Sheet);
  private readonly box = viewChild<ElementRef<HTMLInputElement>>('box');

  /** The thing asked about, kept while the sheet slides away so it does not empty itself on the way out. */
  protected readonly shown = linkedSignal<PriceAsking | null, PriceAsking | null>({
    source: this.prices.asking,
    computation: (now, before) => now ?? before?.value ?? null,
  });

  /** The price alert that waits for this thing already, if one does: a new price takes its place. */
  protected readonly before = computed(() => {
    const thing = this.shown();
    return thing ? this.prices.waiting(thing.variant) : undefined;
  });

  /** The name of the field, which says that a new price takes the place of the one that waits. */
  protected readonly label = computed(() => (this.before() ? this.wording.t('A new price, in rupees') : this.wording.t('Your price, in rupees')));

  /** The price as typed, such as "499". */
  protected readonly amount = signal('');

  /** The words to agree to for the price typed, from the server. Null while there are none for it. */
  protected readonly offer = signal<PriceAlertOffer | null>(null);

  /** The words for the price typed are on their way. */
  protected readonly loading = signal(false);

  /** What is wrong with the price typed, such as "It costs ₹649 now. Please say a lower price." */
  protected readonly wrong = signal('');

  /** Why there is nothing to agree to, such as "This is not sold any more." */
  protected readonly trouble = signal('');

  /** Why "Yes" did not work. */
  protected readonly error = signal('');

  protected readonly busy = signal(false);

  /** The number of the account, '' for a guest, null until the server has said. */
  private readonly phone = computed(() => {
    const me = this.account.me();
    return me ? (me.phone ?? '') : null;
  });

  /** A guest went to sign in for this thing, from this page. */
  private pending: { thing: PriceAsking; from: string; at: number } | null = null;

  /** Counts the prices asked about, so that an answer that was overtaken changes nothing. */
  private turn = 0;

  private timer: ReturnType<typeof setTimeout> | undefined;

  constructor() {
    afterRenderEffect(() => {
      if (this.prices.asking()) {
        this.sheet().open();
        // the price is what there is to say: it is chosen, so that a price typed takes its place
        pick(untracked(this.box));
      } else {
        this.sheet().close();
      }
    });
    // it starts anew each time it opens, and when someone signs in or out meanwhile: from the price that waits, or
    // from a tenth less than the price now
    effect(() => {
      const thing = this.prices.asking();
      this.phone();
      untracked(() => {
        // while it slides away it keeps what it showed
        if (!thing) return;
        const before = this.prices.waiting(thing.variant);
        this.start(before ? before.atMost.split('.')[0] : suggested(thing.price));
      });
    });
    this.router.events.subscribe((e) => {
      if (e instanceof NavigationStart) this.prices.asking.set(null);
      else if (e instanceof NavigationEnd) this.cameBack(e.urlAfterRedirects);
    });
  }

  protected typed(text: string): void {
    this.start(text, PAUSE);
  }

  protected close(): void {
    // the sheet goes first, so that a message that follows shows on the page, once
    this.sheet().close();
    this.prices.asking.set(null);
  }

  /** The sign-in page goes back where it came from, and the sheet opens there again. */
  protected signIn(thing: PriceAsking): void {
    this.pending = { thing, from: page(this.router.url), at: Date.now() };
    this.close();
    void this.router.navigateByUrl('/account');
  }

  protected async yes(): Promise<void> {
    const offer = this.offer();
    if (this.busy() || !offer) return;
    this.busy.set(true);
    this.error.set('');
    const before = this.before();
    try {
      await this.prices.want(offer);
      this.close();
      const atMost = rupees(offer.atMost);
      const said = this.account.me()?.email
        ? this.wording.t('We will text and email you once when it costs {atMost} or less.', { atMost })
        : this.wording.t('We will text you once when it costs {atMost} or less.', { atMost });
      // a price that took the place of another cannot be undone by stopping it
      this.messages.say(
        said,
        before
          ? undefined
          : { label: this.wording.t('Undo'), run: () => void this.prices.stop(offer.variant).catch((e) => this.messages.say(why(e))) },
      );
    } catch (e) {
      const about = e instanceof Wrong && e.status === 422 ? e.fields : {};
      if (about['words'] || about['atMost']) {
        // the price now or the words changed meanwhile: what there is to agree to is read again
        this.start(this.amount());
        if (about['words']) this.error.set(about['words']);
      } else {
        this.error.set(why(e));
      }
    } finally {
      this.busy.set(false);
    }
  }

  /** A new price to ask the words for, after a pause while it is being typed. */
  private start(text: string, pause = 0): void {
    clearTimeout(this.timer);
    const turn = ++this.turn;
    const price = wholeRupees(text);
    this.amount.set(text);
    this.offer.set(null);
    this.loading.set(false);
    this.wrong.set('');
    this.trouble.set('');
    this.error.set('');
    if (!this.phone() || !text.trim()) return;
    if (!price) {
      this.wrong.set(WHOLE_RUPEES);
      return;
    }
    this.loading.set(true);
    this.timer = setTimeout(() => void this.words(turn, price), pause);
  }

  private async words(turn: number, price: string): Promise<void> {
    const thing = this.prices.asking();
    if (!thing || turn !== this.turn) return;
    try {
      const offer = await this.prices.offer(thing.variant, price);
      if (turn === this.turn) this.offer.set(offer);
    } catch (e) {
      if (turn !== this.turn) return;
      const about = e instanceof Wrong ? e.fields : {};
      if (about['atMost']) this.wrong.set(about['atMost']);
      else this.trouble.set(why(e));
    } finally {
      if (turn === this.turn) this.loading.set(false);
    }
  }

  /** Signed in and back on the page where the guest was, soon after: the sheet opens again. */
  private cameBack(url: string): void {
    const pending = this.pending;
    // still a guest: the sign-in may come yet
    if (!pending || !this.phone()) return;
    this.pending = null;
    if (page(url) === pending.from && Date.now() - pending.at < SOON) this.prices.open(pending.thing);
  }
}
