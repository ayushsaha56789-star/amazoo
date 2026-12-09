import { isPlatformBrowser } from '@angular/common';
import {
  afterNextRender,
  Component,
  computed,
  inject,
  Injector,
  input,
  linkedSignal,
  PLATFORM_ID,
  signal,
} from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Icon, Messages, type OrderPage } from 'ui';

import { Account } from '../core/account';
import { Refused } from '../core/api';
import { Complaints } from '../core/complaints';
import { Orders, Wrong } from '../core/orders';
import { placedOn } from '../orders/when';
import { type About, ABOUTS } from './words';
import { T, Tx, injectWords } from '../words/t';

/** The boxes of the form, in the order they are on the page: the first one that is wrong gets the focus. */
const BOXES = ['about', 'order', 'words'] as const;

/** As long as the server takes. */
const LONGEST = 2000;

/**
 * Making a complaint, without writing to anyone: what it is about, the order if it is about one, and what happened.
 * A text confirms it at once with its number; a person answers within 48 hours, and the shop resolves it within a
 * month. "?order=123-456-789" chooses the order, from the page of that order.
 */
@Component({
  selector: 'shop-new-complaint',
  imports: [RouterLink, Icon, T, Tx],
  template: `
    <div class="in page">
      <a class="lk back" routerLink="/complaints"><ui-icon name="back" />{{ 'Your complaints' | t }}</a>
      <h1 class="d" tabindex="-1">{{ 'Make a complaint' | t }}</h1>
      @if (!account.signedIn()) {
        <div class="panel lone" animate.enter="rise">
          <p class="h">{{ 'Please sign in first.' | t }}</p>
          <p class="m">{{ 'Your complaints are kept with your mobile number, and we text you about each one.' | t }}</p>
          <a class="btn p" routerLink="/account">{{ 'Sign in' | t }}</a>
        </div>
      } @else {
        @let s = said();
        <form class="panel form" novalidate (submit)="$event.preventDefault(); send()" animate.enter="rise">
          <p>
            {{ account.me()?.email ? ('Tell us what went wrong. We text you the number of your complaint at once, and email you a copy of it. A person answers within 48 hours, and we resolve it within one month.' | t) : ('Tell us what went wrong. We text you the number of your complaint at once. A person answers within 48 hours, and we resolve it within one month.' | t) }}
          </p>

          <fieldset id="complaint-about" tabindex="-1" aria-describedby="complaint-about-said">
            <legend class="l">{{ 'What is it about?' | t }}</legend>
            <div class="opts">
              @for (a of ABOUTS; track a[0]) {
                <label class="opt">
                  <input
                    type="radio"
                    name="complaint-about"
                    [value]="a[0]"
                    [checked]="about() === a[0]"
                    (change)="about.set(a[0])"
                  />
                  <span>{{ a[1] | tx }}</span>
                </label>
              }
            </div>
            <p class="err said" id="complaint-about-said">{{ s['about'] | tx }}</p>
          </fieldset>

          <div class="field">
            <label class="l" for="complaint-order">{{ 'Which order? You may leave this out' | t }}</label>
            <select
              #which
              id="complaint-order"
              class="field-in pick"
              (change)="chosen.set(which.value)"
              [attr.aria-invalid]="s['order'] ? true : null"
              aria-describedby="complaint-order-said"
            >
              <option value="" [selected]="!chosen()">{{ 'None' | t }}</option>
              @for (o of choices(); track o.number) {
                <option [value]="o.number" [selected]="o.number === chosen()">{{ o.label }}</option>
              }
            </select>
            <p class="err said" id="complaint-order-said">{{ s['order'] | tx }}</p>
          </div>

          <div class="field">
            <label class="l" for="complaint-words">{{ 'What happened?' | t }}</label>
            <textarea
              #more
              id="complaint-words"
              class="field-in words"
              rows="6"
              [attr.maxlength]="LONGEST"
              [value]="words()"
              (input)="words.set(more.value)"
              [attr.aria-invalid]="s['words'] ? true : null"
              aria-describedby="complaint-words-said complaint-words-hint"
            ></textarea>
            <p class="m small" id="complaint-words-hint">
              {{ 'Up to 2,000 letters. Please leave out card numbers and passwords: we never ask for them.' | t }}
            </p>
            <p class="err said" id="complaint-words-said">{{ s['words'] | tx }}</p>
          </div>

          <div class="go">
            <button class="btn p" type="submit" [disabled]="busy()">{{ 'Send the complaint' | t }}</button>
          </div>
          @if (s['phone']; as p) {
            <p class="err" role="status">{{ p }} <a class="lk" routerLink="/account">{{ 'Sign in' | t }}</a></p>
          } @else if (wrong(); as w) {
            <p class="err" role="status">{{ w | tx }}</p>
          }
        </form>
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
    .page > * {
      max-width: 760px;
    }
    .back {
      justify-self: start;
      display: inline-flex;
      align-items: center;
      gap: 6px;
    }
    h1,
    p {
      margin: 0;
    }
    .lone {
      display: grid;
      gap: 12px;
      justify-items: start;
      width: min(100%, 480px);
    }
    .form {
      display: grid;
      gap: 16px;
      justify-items: start;
    }
    fieldset {
      border: 0;
      margin: 0;
      padding: 0;
      min-width: 0;
      width: 100%;
      display: grid;
      gap: 8px;
    }
    fieldset:focus {
      outline: 0;
    }
    legend {
      padding: 0;
      margin-bottom: 8px;
    }
    .opts {
      display: flex;
      flex-wrap: wrap;
      gap: 4px 24px;
    }
    .opt {
      display: inline-flex;
      align-items: center;
      gap: 10px;
      min-height: var(--tap);
      cursor: pointer;
    }
    input[type='radio'] {
      width: 20px;
      height: 20px;
      flex: none;
      margin: 0;
      accent-color: var(--acc);
    }
    .field {
      display: grid;
      gap: 6px;
      width: 100%;
    }
    .pick {
      appearance: auto;
      padding-right: 8px;
      max-width: 400px;
    }
    .words {
      height: auto;
      min-height: 144px;
      padding: 12px 14px;
      resize: vertical;
      font: inherit;
    }
    .said,
    .small {
      font-size: 14px;
      line-height: 20px;
    }
    .said:empty {
      display: none;
    }
    .go {
      display: flex;
      flex-wrap: wrap;
      gap: 8px 12px;
    }
  `,
})
export class NewComplaintScreen {
  /** From the address: "?order=123-456-789", from the page of that order. */
  readonly order = input<string>();

  protected readonly account = inject(Account);
  private readonly complaints = inject(Complaints);
  private readonly orders = inject(Orders);
  private readonly messages = inject(Messages);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  /** The shop's words: "words" are the ones typed here. */
  private readonly wording = injectWords();

  protected readonly about = signal<About | ''>('');
  /** The number of the order it is about, or nothing. */
  protected readonly chosen = linkedSignal(() => this.order() ?? '');
  protected readonly words = signal('');
  /** The placed orders of the account, newest first; none until the server has said. */
  private readonly placed = signal<OrderPage[]>([]);

  /** The orders to choose from; one chosen in the address is there while the list is on its way. */
  protected readonly choices = computed(() => {
    const list = this.placed().map((o) => ({ number: o.number, label: this.wording.t('{number}, placed {placedOn}', { number: o.number, placedOn: placedOn(o.placedAt) }) }));
    const chosen = this.chosen();
    return chosen && !list.some((o) => o.number === chosen) ? [{ number: chosen, label: chosen }, ...list] : list;
  });

  protected readonly busy = signal(false);
  /** What the server said of each box, such as {words: "…"}. */
  protected readonly said = signal<Readonly<Record<string, string>>>({});
  protected readonly wrong = signal('');

  protected readonly ABOUTS = ABOUTS;
  protected readonly LONGEST = LONGEST;

  constructor() {
    if (!isPlatformBrowser(inject(PLATFORM_ID))) return;
    // an order that was never placed cannot be complained about: it is not in the list
    this.orders
      .mine()
      .then((list) => this.placed.set(list.filter((o) => o.status !== 'WAITING' && o.status !== 'LAPSED')))
      .catch(() => undefined);
  }

  protected async send(): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.said.set({});
    this.wrong.set('');
    const about = this.about();
    try {
      const made = await this.complaints.make({
        ...(about ? { about } : {}),
        order: this.chosen(),
        words: this.words(),
      });
      this.messages.say(
        this.account.me()?.email
          ? this.wording.t('Thank you. We texted you the number of your complaint, {number}, and emailed you a copy.', { number: made.number })
          : this.wording.t('Thank you. We texted you the number of your complaint, {number}.', { number: made.number }),
      );
      void this.router.navigate(['/complaints', made.number], { replaceUrl: true });
    } catch (e) {
      const fields = e instanceof Wrong ? e.fields : {};
      if (Object.keys(fields).length) {
        this.said.set(fields);
        this.focus(BOXES.find((b) => fields[b]));
      } else {
        this.wrong.set(e instanceof Refused ? e.message : this.wording.t('That did not work. Please try again.'));
      }
    } finally {
      this.busy.set(false);
    }
  }

  private focus(box: string | undefined): void {
    if (!box) return;
    afterNextRender(() => document.getElementById(`complaint-${box}`)?.focus(), { injector: this.injector });
  }
}
