import { afterNextRender, Component, computed, inject, Injector, input, output, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { type OrderLine, type OrderPage, type ReturnAsk, rupees, Rupees, Sentence } from 'ui';

import { text } from '../cart/money';
import { Account } from '../core/account';
import { Refused } from '../core/api';
import { Orders, Wrong } from '../core/orders';
import { paid } from './money-back';
import { onDay } from './when';
import { T, Tx, injectWords, w } from '../words/t';

type Reason = NonNullable<ReturnAsk['reason']>;
type To = NonNullable<ReturnAsk['refundTo']>;
type Note = NonNullable<OrderPage['returning']>;

const REASONS: readonly (readonly [Reason, string])[] = [
  ['DAMAGED', w('It came broken or damaged')],
  ['WRONG', w('It is not what I ordered')],
  ['DIFFERENT', w('It looks different from the photos')],
  ['FIT', w('It does not fit')],
  ['MIND', w('I changed my mind')],
  ['OTHER', w('Something else')],
];

/** The boxes of the form, in the order they are on the page: the first one that is wrong gets the focus. */
const BOXES = ['things', 'reason', 'words', 'refundTo', 'upi', 'account', 'accountAgain', 'ifsc', 'holder'] as const;

/**
 * Sending things back, on the page of a delivered order: within the days of each thing, 7 for most, without writing to
 * anyone. A thing whose days are over, or that cannot be sent back, can still come back within 7 days when it arrived
 * damaged, wrong, or different from its photos; then the reason must say so. The shopper ticks
 * what goes back, may say why, and says where the money goes; the sentence above the button says how much and where
 * before they confirm. Once asked, the return shows how far it is, and can be stopped until a courier is on the way.
 * The UPI ID or bank account is typed only here and sent once: it is not kept in the browser. The money of an order
 * paid online goes back to how it was paid, so nothing is typed for it. A guest signs in with the number of the order
 * first, and comes back here: a browser that others use too must not let them say where the money goes, nor send its
 * things back.
 */
@Component({
  selector: 'shop-send-back',
  imports: [RouterLink, Rupees, T, Sentence, Tx],
  template: `
    @let o = order();
    @if (o.returning; as r) {
      <section class="panel back" aria-labelledby="return" animate.enter="rise">
        <h2 class="h" id="return">{{ TITLES[r.step] | tx }}</h2>
        @switch (r.step) {
          @case ('ASKED') {
            <p>{{ 'We text you when a courier comes to collect it. Please keep the things unused, in their box.' | t }}</p>
          }
          @case ('COLLECTING') {
            <p>
              <ui-t [text]="'{courier} comes to collect it, parcel number {0}. Please have the things ready in their box.' | t: { courier: (r.pickup?.courier) }"><ng-template><b>{{ r.pickup?.tracking }}</b></ng-template></ui-t>
            </p>
            @if (r.pickup?.link; as link) {
              <a class="lk" [href]="link" target="_blank" rel="noopener">{{ 'Follow the pickup' | t }}</a>
            }
          }
          @case ('RECEIVED') {
            <p><ui-t [text]="'It is back with us and fine. We send {0} {goesTo} soon.' | t: { goesTo: goesTo(r) }"><ng-template><b>{{ r.money | rupees }}</b></ng-template></ui-t></p>
          }
          @case ('REFUNDED') {
            <p><ui-t [text]="'We sent {0} {goesTo}.' | t: { goesTo: goesTo(r) }"><ng-template><b>{{ r.money | rupees }}</b></ng-template></ui-t></p>
            @if (online()) {
              <p class="m small">{{ 'Your bank shows it within 5 to 7 working days.' | t }}</p>
            } @else {
              <p class="m small">{{ 'The bank\\'s reference is {reference}.' | t: { reference: r.reference } }}</p>
            }
          }
          @case ('REFUSED') {
            <p>{{ 'We are sorry, we cannot take these things back. {refusedBecause}' | t: { refusedBecause: r.refusedBecause } }}</p>
          }
        }
        @if (r.step === 'ASKED' || r.step === 'COLLECTING') {
          <p class="m">
            {{ 'When the things are back with us and checked, we send {money} {goesTo}.' | t: { money: (r.money | rupees), goesTo: goesTo(r) } }}
          </p>
        }
        @if (r.step !== 'REFUSED') {
          <ol class="track" [attr.aria-label]="'Where your return is' | t">
            @for (s of r.track; track s.step) {
              <li [class.done]="s.done">
                <span class="dot" aria-hidden="true"></span>
                <span>{{ TRACK[s.step] | tx }}</span>
                <span class="unseen">{{ s.done ? (', done' | t) : (', still to come' | t) }}</span>
              </li>
            }
          </ol>
        }
        <ul class="what" [attr.aria-label]="'What goes back' | t">
          @for (p of r.things; track p.position) {
            @if (o.lines[p.position]; as l) {
              <li>{{ p.quantity }} × {{ l.name }}<span class="m">{{ kind(l) }}</span></li>
            }
          }
        </ul>
        @if (r.canWithdraw) {
          @if (stopping()) {
            <div class="ask" role="group" [attr.aria-label]="'Stop this return?' | t">
              <p>{{ 'Stop this return? You keep the things.' | t }}</p>
              <button class="btn" type="button" (click)="stop()" [disabled]="busy()">{{ 'Yes, stop it' | t }}</button>
              <button class="btn p" type="button" (click)="stopping.set(false)">{{ 'No, send them back' | t }}</button>
            </div>
          } @else {
            <button class="btn" type="button" (click)="stopping.set(true)">{{ 'Stop the return' | t }}</button>
          }
        }
        @if (wrong(); as w) {
          <p class="err" role="status">{{ w | tx }}</p>
        }
      </section>
    } @else if (o.returnBy; as last) {
      <section class="panel back" aria-labelledby="return" animate.enter="rise">
        <h2 class="h" id="return">{{ 'Send things back' | t }}</h2>
        @if (stopped()) {
          <p role="status">{{ 'Your return is stopped. You keep the things.' | t }}</p>
        }
        @if (!o.canReturn) {
          <p class="m">{{ 'The days to send things back ended on {onDay}.' | t: { onDay: onDay(last) } }}</p>
        } @else if (!open()) {
          <p>
            <ui-t [text]="'You can send things back until {0}: unused, with their tags, in their box. A courier collects them, and {howBack}.' | t: { howBack: howBack() }"><ng-template><b>{{ onDay(last) | tx }}</b></ng-template></ui-t>
          </p>
          @if (ownDays()) {
            <p class="m">{{ 'Some things have days of their own: you see them when you choose what goes back.' | t }}</p>
          }
          @if (shopper.signedIn()) {
            <button class="btn" type="button" (click)="start()">{{ 'Send things back' | t }}</button>
          } @else {
            <p class="m">
              {{ online() ? ('First sign in with the number of this order, {phone}, so that only you can send its things back. We text you a code.' | t: { phone: o.phone }) : ('First sign in with the number of this order, {phone}, so that only you can say where your money goes. We text you a code.' | t: { phone: o.phone }) }}
            </p>
            <a class="btn" routerLink="/account" [state]="{ phone: o.phone, then: '/orders/' + o.number }">
              {{ 'Sign in to send things back' | t }}
            </a>
          }
          @if (wrong(); as w) {
            <p class="err" role="status">{{ w | tx }}</p>
          }
        } @else {
          @let s = said();
          <form class="form" novalidate (submit)="$event.preventDefault(); send()">
            <fieldset id="back-things" tabindex="-1" aria-describedby="back-things-said">
              <legend class="l">{{ 'What do you send back?' | t }}</legend>
              @for (l of o.lines; track $index; let i = $index) {
                @let n = picked()[i] ?? 0;
                @let note = days(l, last);
                <div class="pick">
                  <label class="row">
                    <input
                      #box
                      type="checkbox"
                      [checked]="n > 0"
                      [disabled]="l.back === 'NO'"
                      [attr.aria-describedby]="note ? 'back-days-' + i : null"
                      (change)="tick(i, l.quantity, box.checked)"
                    />
                    <span class="name">{{ l.name }}<span class="m">{{ kind(l) }}</span></span>
                    <span class="m money">{{ l.quantity > 1 ? ('{each} each' | t: { each: (l.each | rupees) }) : (l.each | rupees) }}</span>
                  </label>
                  @if (l.quantity > 1 && n > 0) {
                    <label class="how">
                      <span class="l">{{ 'How many' | t }}</span>
                      <select #many class="field-in pick-n" (change)="count(i, +many.value)">
                        @for (k of upTo(l.quantity); track k) {
                          <option [value]="k" [selected]="k === n">{{ k }}</option>
                        }
                      </select>
                    </label>
                  }
                  @if (note) {
                    <p class="m small days" [id]="'back-days-' + i">{{ note | tx }}</p>
                  }
                </div>
              }
              <p class="err said" id="back-things-said">{{ s['things'] | tx }}</p>
            </fieldset>

            <div class="field">
              <label class="l" for="back-reason">
                {{ needsWhy() ? ('Why? Please say what was wrong' | t) : ('Why? You may leave this out' | t) }}
              </label>
              <select
                #why
                id="back-reason"
                class="field-in pick-why"
                (change)="reason.set($any(why.value))"
                [attr.aria-invalid]="s['reason'] ? true : null"
                aria-describedby="back-reason-said"
              >
                <option value="" [selected]="!reason()">{{ 'Choose, if you like…' | t }}</option>
                @for (w of REASONS; track w[0]) {
                  <option [value]="w[0]" [selected]="w[0] === reason()">{{ w[1] | tx }}</option>
                }
              </select>
              <p class="err said" id="back-reason-said">{{ s['reason'] | tx }}</p>
            </div>

            <div class="field">
              <label class="l" for="back-words">{{ 'Anything to add? You may leave this out' | t }}</label>
              <textarea
                #more
                id="back-words"
                class="field-in words"
                rows="2"
                maxlength="300"
                [value]="words()"
                (input)="words.set(more.value)"
                [attr.aria-invalid]="s['words'] ? true : null"
                aria-describedby="back-words-said"
              ></textarea>
              <p class="err said" id="back-words-said">{{ s['words'] | tx }}</p>
            </div>

            @if (online()) {
              <div class="field" id="back-refundTo" tabindex="-1">
                <p class="l">{{ 'Where does the money go?' | t }}</p>
                <p>{{ 'Back to how you paid. Your bank shows it within 5 to 7 working days after we send it.' | t }}</p>
                <p class="err said" id="back-refundTo-said">{{ s['refundTo'] | tx }}</p>
              </div>
            } @else {
              <fieldset id="back-refundTo" tabindex="-1" aria-describedby="back-refundTo-said back-kept">
                <legend class="l">{{ 'Where should the money go?' | t }}</legend>
                <div class="opts">
                  <label class="opt">
                    <input
                      type="radio"
                      name="back-to"
                      value="UPI"
                      [checked]="to() === 'UPI'"
                      (change)="to.set('UPI')"
                    />
                    <span>{{ 'UPI ID' | t }}</span>
                  </label>
                  <label class="opt">
                    <input
                      type="radio"
                      name="back-to"
                      value="BANK"
                      [checked]="to() === 'BANK'"
                      (change)="to.set('BANK')"
                    />
                    <span>{{ 'Bank account' | t }}</span>
                  </label>
                </div>
                <p class="err said" id="back-refundTo-said">{{ s['refundTo'] | tx }}</p>
                @if (to() === 'UPI') {
                  <div class="field">
                    <label class="l" for="back-upi">{{ 'UPI ID' | t }}</label>
                    <input
                      #upiBox
                      id="back-upi"
                      class="field-in"
                      autocomplete="off"
                      autocapitalize="none"
                      spellcheck="false"
                      placeholder="name@okaxis"
                      maxlength="170"
                      [value]="upi()"
                      (input)="upi.set(upiBox.value)"
                      [attr.aria-invalid]="s['upi'] ? true : null"
                      aria-describedby="back-upi-said"
                    />
                    <p class="err said" id="back-upi-said">{{ s['upi'] | tx }}</p>
                  </div>
                } @else if (to() === 'BANK') {
                  <div class="boxes">
                    <div class="field">
                      <label class="l" for="back-account">{{ 'Account number' | t }}</label>
                      <input
                        #accountBox
                        id="back-account"
                        class="field-in"
                        inputmode="numeric"
                        autocomplete="off"
                        maxlength="30"
                        [value]="account()"
                        (input)="account.set(accountBox.value)"
                        [attr.aria-invalid]="s['account'] ? true : null"
                        aria-describedby="back-account-said"
                      />
                      <p class="err said" id="back-account-said">{{ s['account'] | tx }}</p>
                    </div>
                    <div class="field">
                      <label class="l" for="back-accountAgain">{{ 'Account number again' | t }}</label>
                      <input
                        #againBox
                        id="back-accountAgain"
                        class="field-in"
                        inputmode="numeric"
                        autocomplete="off"
                        maxlength="30"
                        [value]="accountAgain()"
                        (input)="accountAgain.set(againBox.value)"
                        [attr.aria-invalid]="s['accountAgain'] ? true : null"
                        aria-describedby="back-accountAgain-said"
                      />
                      <p class="err said" id="back-accountAgain-said">{{ s['accountAgain'] | tx }}</p>
                    </div>
                    <div class="field half">
                      <label class="l" for="back-ifsc">{{ 'IFSC of the branch' | t }}</label>
                      <input
                        #ifscBox
                        id="back-ifsc"
                        class="field-in"
                        autocomplete="off"
                        autocapitalize="characters"
                        spellcheck="false"
                        placeholder="SBIN0001234"
                        maxlength="20"
                        [value]="ifsc()"
                        (input)="ifsc.set(ifscBox.value)"
                        [attr.aria-invalid]="s['ifsc'] ? true : null"
                        aria-describedby="back-ifsc-said"
                      />
                      <p class="err said" id="back-ifsc-said">{{ s['ifsc'] | tx }}</p>
                    </div>
                    <div class="field half">
                      <label class="l" for="back-holder">{{ 'Name on the account' | t }}</label>
                      <input
                        #holderBox
                        id="back-holder"
                        class="field-in"
                        autocomplete="name"
                        maxlength="100"
                        [value]="holder()"
                        (input)="holder.set(holderBox.value)"
                        [attr.aria-invalid]="s['holder'] ? true : null"
                        aria-describedby="back-holder-said"
                      />
                      <p class="err said" id="back-holder-said">{{ s['holder'] | tx }}</p>
                    </div>
                  </div>
                }
                <p class="m small" id="back-kept">
                  {{ 'We use it only to send your money back, and do not keep it once the money is sent.' | t }}
                </p>
              </fieldset>
            }

            <p class="total" aria-live="polite">{{ sentence() }}</p>
            <div class="go">
              <button class="btn p" type="submit" [disabled]="busy()">{{ 'Confirm the return' | t }}</button>
              <button class="btn" type="button" (click)="open.set(false)">{{ 'Not now' | t }}</button>
            </div>
            @if (wrong(); as w) {
              <p class="err" role="status">{{ w | tx }}</p>
            }
          </form>
        }
      </section>
    }
  `,
  styles: `
    :host {
      display: contents;
    }
    .back,
    .form {
      display: grid;
      gap: 12px;
      align-content: start;
      justify-items: start;
    }
    .back .h {
      margin: 0;
    }
    p {
      margin: 0;
    }
    .form {
      width: 100%;
      gap: 16px;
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
    .pick {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 8px 16px;
      padding: 4px 0;
      border-bottom: 1px solid var(--line);
    }
    .pick:last-of-type {
      border-bottom: 0;
    }
    .row {
      flex: 1 1 260px;
      display: flex;
      align-items: center;
      gap: 12px;
      min-height: var(--tap);
      cursor: pointer;
    }
    .row:has(:disabled) {
      cursor: default;
    }
    /* a thing's own days, under its name */
    .days {
      flex-basis: 100%;
      margin: -4px 0 4px 32px;
    }
    .name {
      flex: 1;
      overflow-wrap: anywhere;
    }
    input[type='checkbox'],
    input[type='radio'] {
      width: 20px;
      height: 20px;
      flex: none;
      margin: 0;
      accent-color: var(--acc);
    }
    .how {
      display: flex;
      align-items: center;
      gap: 8px;
    }
    .pick-n {
      width: 88px;
      appearance: auto;
      padding-right: 8px;
    }
    .pick-why {
      appearance: auto;
      padding-right: 8px;
      max-width: 400px;
    }
    .field {
      display: grid;
      gap: 6px;
      width: 100%;
      grid-column: 1 / -1;
      align-content: start;
    }
    .field.half {
      grid-column: auto;
    }
    .boxes {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: 12px 16px;
      width: 100%;
    }
    .words {
      height: auto;
      min-height: 72px;
      padding: 12px 14px;
      resize: vertical;
      font: inherit;
    }
    .opts {
      display: flex;
      flex-wrap: wrap;
      gap: 8px 24px;
    }
    .opt {
      display: inline-flex;
      align-items: center;
      gap: 10px;
      min-height: var(--tap);
      cursor: pointer;
    }
    .said {
      font-size: 14px;
      line-height: 20px;
    }
    .said:empty {
      display: none;
    }
    .total {
      font-weight: 600;
      padding: 12px 16px;
      border-radius: var(--radius);
      background: var(--s1);
      justify-self: stretch;
    }
    .go,
    .ask {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 8px 12px;
    }
    .what {
      margin: 0;
      padding-left: 20px;
    }
    .money {
      font-variant-numeric: tabular-nums;
      white-space: nowrap;
    }
    .small {
      font-size: 14px;
      line-height: 20px;
    }
    .rise {
      animation: rise var(--t-move) var(--ease);
    }
    .track {
      display: flex;
      flex-wrap: wrap;
      gap: 8px 20px;
      margin: 4px 0 0;
      padding: 0;
      list-style: none;
    }
    .track li {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      color: var(--mut);
    }
    .track .dot {
      width: 10px;
      height: 10px;
      border-radius: 50%;
      border: 2px solid currentColor;
    }
    .track .done {
      color: inherit;
      font-weight: 600;
    }
    .track .done .dot {
      background: currentColor;
    }
    @media (max-width: 560px) {
      .boxes {
        grid-template-columns: minmax(0, 1fr);
      }
      .field.half {
        grid-column: 1 / -1;
      }
    }
  `,
})
export class SendBack {
  readonly order = input.required<OrderPage>();
  /** The order as it is after a step: the page shows it in place of the one it had. */
  readonly changed = output<OrderPage>();

  private readonly orders = inject(Orders);
  private readonly injector = inject(Injector);
  /** Who is shopping: only the account of the order sends things back. */
  protected readonly shopper = inject(Account);
  /** The shop's words: "words" are the ones typed here. */
  private readonly wording = injectWords();

  protected readonly open = signal(false);
  /** How many of each thing of the order go back, by its place in the order; none when not there. */
  protected readonly picked = signal<Readonly<Record<number, number>>>({});
  protected readonly reason = signal<Reason | ''>('');
  protected readonly words = signal('');
  protected readonly to = signal<To | ''>('');
  protected readonly upi = signal('');
  protected readonly account = signal('');
  protected readonly accountAgain = signal('');
  protected readonly ifsc = signal('');
  protected readonly holder = signal('');

  protected readonly busy = signal(false);
  protected readonly stopping = signal(false);
  protected readonly stopped = signal(false);
  /** What the server said of each box, such as {upi: "…"}. */
  protected readonly said = signal<Readonly<Record<string, string>>>({});
  protected readonly wrong = signal('');

  protected readonly REASONS = REASONS;
  protected readonly TITLES: Readonly<Record<string, string>> = {
    ASKED: w('Your return is asked for'),
    COLLECTING: w('A courier collects your return'),
    RECEIVED: w('Your return is back with us'),
    REFUNDED: w('Your money is sent back'),
    REFUSED: w('We could not take your return'),
    WITHDRAWN: w('Your return is stopped'),
  };
  protected readonly TRACK: Readonly<Record<string, string>> = {
    ASKED: w('Asked'),
    COLLECTING: w('Pickup booked'),
    RECEIVED: w('Back with us'),
    REFUNDED: w('Money sent'),
  };
  protected readonly onDay = onDay;

  /** The order was paid online: its money goes back to how it was paid, so nothing is typed for it. */
  protected readonly online = computed(() => {
    const o = this.order();
    return o.pay === 'ONLINE' && o.paid;
  });

  /** How the money comes back, said before a return is asked. */
  protected readonly howBack = computed(() =>
    this.online() ? w('the money goes back to how you paid') : w('we send the money to your UPI ID or bank account'),
  );

  /** What goes back is worth this much, in paise: what was paid for it, so less its share of a coupon. */
  private readonly worth = computed(() => {
    const picked = this.picked();
    return this.order().lines.reduce((sum, l, i) => sum + paid(l, picked[i] ?? 0), 0);
  });

  /** Where the money goes, as the shopper typed it so far. */
  private readonly where = computed(() => {
    if (this.to() === 'UPI') {
      const id = this.upi().replace(/\s+/g, '').toLowerCase();
      return id ? this.wording.t('the UPI ID {id}', { id }) : this.wording.t('your UPI ID');
    }
    if (this.to() === 'BANK') {
      const digits = this.account().replace(/\D/g, '');
      return digits.length >= 4 ? this.wording.t('the bank account ending {digits}', { digits: digits.slice(-4) }) : this.wording.t('your bank account');
    }
    return '';
  });

  /** How much comes back and where, said before the return is confirmed. */
  protected readonly sentence = computed(() => {
    const worth = this.worth();
    if (!worth) return this.wording.t('Tick what you send back, and we say here how much comes back to you.');
    const money = rupees(text(worth));
    // the prices of the list are before the coupon: what comes back is what was paid
    const coupon = this.order().discount ? ' ' + this.wording.t('That is what you paid for them, after the coupon.') : '';
    if (this.online()) {
      return this.wording.t('We send {money} back to how you paid when the things are back with us and checked.', { money }) + coupon;
    }
    const where = this.where();
    return where
      ? this.wording.t('We send {money} to {where} when the things are back with us and checked.', { money, where }) + coupon
      : this.wording.t('We send {money} back when the things are back with us and checked.', { money }) + coupon + ' ' + this.wording.t('Choose where it goes.');
  });

  /** Some things of the order have days of their own, or cannot be sent back. */
  protected readonly ownDays = computed(() => {
    const o = this.order();
    return o.lines.some((l) => l.back !== 'ANY' || (l.returnBy && l.returnBy !== o.returnBy));
  });

  /** A thing that comes back only when something was wrong with it is chosen, so the reason must say what. */
  protected readonly needsWhy = computed(() => {
    const picked = this.picked();
    return this.order().lines.some((l, i) => (picked[i] ?? 0) > 0 && l.back === 'FAULT');
  });

  protected start(): void {
    this.stopped.set(false);
    this.wrong.set('');
    this.said.set({});
    // one thing in the order: it is the one that goes back
    const lines = this.order().lines;
    if (lines.length === 1 && !Object.keys(this.picked()).length) this.picked.set({ 0: lines[0].quantity });
    this.open.set(true);
  }

  protected tick(position: number, quantity: number, on: boolean): void {
    this.picked.update((p) => ({ ...p, [position]: on ? quantity : 0 }));
  }

  protected count(position: number, quantity: number): void {
    this.picked.update((p) => ({ ...p, [position]: quantity }));
  }

  protected upTo(n: number): number[] {
    return Array.from({ length: n }, (_, i) => i + 1);
  }

  /**
   * What the days of one thing say, when they are not the order's: "It can go back until Monday, 7 December.", why it
   * comes back only when something was wrong with it, or that it cannot go back any more. Nothing for the rest.
   */
  protected days(l: OrderLine, last: string): string {
    const fault = w('when it arrived damaged, wrong, or different from its photos');
    switch (l.back) {
      case 'NO':
        return l.returnBy ? this.wording.t('Its days to send it back ended on {returnBy}.', { returnBy: onDay(l.returnBy) }) : this.wording.t('It cannot be sent back.');
      case 'FAULT':
        return l.returnBy
          ? this.wording.t('Its {returnDays} days to send it back ended on {returnBy}. It can still come back {fault}.', { returnDays: l.returnDays, returnBy: onDay(l.returnBy), fault })
          : this.wording.t('It cannot be sent back, only {fault}.', { fault });
      default:
        return l.returnBy && l.returnBy !== last ? this.wording.t('It can go back until {returnBy}.', { returnBy: onDay(l.returnBy) }) : '';
    }
  }

  /** Where the money of the return goes: "back to how you paid", or "to your UPI ID as***@okaxis". */
  protected goesTo(r: Note): string {
    return this.online() ? w('back to how you paid') : this.wording.t('to your {sentTo}', { sentTo: this.wording.tx(r.sentTo) });
  }

  /** ", Pink, size M", or nothing for a thing that comes in one kind only. */
  protected kind(l: OrderLine): string {
    return [l.colour, l.size ? this.wording.t('size {size}', { size: l.size }) : ''].filter((k) => k).map((k) => `, ${k}`).join('');
  }

  protected async send(): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.said.set({});
    this.wrong.set('');
    // an order paid online sends no "where": its money goes back to how it was paid
    const to = this.online() ? '' : this.to();
    const picked = this.picked();
    const ask: ReturnAsk = {
      things: Object.entries(picked)
        .filter(([, quantity]) => quantity > 0)
        .map(([position, quantity]) => ({ position: Number(position), quantity })),
      words: this.words(),
      ...(this.reason() ? { reason: this.reason() as Reason } : {}),
      ...(to ? { refundTo: to } : {}),
      ...(to === 'UPI' ? { upi: this.upi() } : {}),
      ...(to === 'BANK'
        ? { account: this.account(), accountAgain: this.accountAgain(), ifsc: this.ifsc(), holder: this.holder() }
        : {}),
    };
    try {
      const page = await this.orders.giveBack(this.order().number, ask);
      this.forget();
      this.changed.emit(page);
    } catch (e) {
      const { step, signIn, ...fields } = e instanceof Wrong ? e.fields : {};
      if (signIn) {
        // signed out meanwhile, maybe in another tab: nothing typed stays, and the button to sign in shows
        this.forget();
        this.wrong.set(signIn);
        void this.shopper.load();
      } else if (Object.keys(fields).length) {
        this.said.set(fields);
        this.focus(BOXES.find((b) => fields[b]));
      } else if (step) {
        // the order moved on meanwhile: it is shown as it is now
        this.wrong.set(step);
        void this.fresh();
      } else {
        this.wrong.set(e instanceof Refused ? e.message : this.wording.t('That did not work. Please try again.'));
      }
    } finally {
      this.busy.set(false);
    }
  }

  protected async stop(): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.wrong.set('');
    try {
      const page = await this.orders.keep(this.order().number);
      this.stopping.set(false);
      this.stopped.set(true);
      this.changed.emit(page);
    } catch (e) {
      const step = e instanceof Wrong ? e.fields['step'] : undefined;
      this.wrong.set(step ?? (e instanceof Refused ? e.message : this.wording.t('That did not work. Please try again.')));
      this.stopping.set(false);
      void this.fresh();
    } finally {
      this.busy.set(false);
    }
  }

  /** The order afresh, when a step could not be taken because it moved on. */
  private async fresh(): Promise<void> {
    try {
      this.changed.emit(await this.orders.order(this.order().number));
    } catch {
      // the page stays as it was; the message says what happened
    }
  }

  /** Once sent, nothing of where the money goes stays in the page. */
  private forget(): void {
    this.open.set(false);
    this.picked.set({});
    this.reason.set('');
    this.words.set('');
    this.to.set('');
    this.upi.set('');
    this.account.set('');
    this.accountAgain.set('');
    this.ifsc.set('');
    this.holder.set('');
  }

  private focus(box: string | undefined): void {
    if (!box) return;
    afterNextRender(() => document.getElementById(`back-${box}`)?.focus(), { injector: this.injector });
  }
}
