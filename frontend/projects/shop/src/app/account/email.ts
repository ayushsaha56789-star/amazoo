import { isPlatformBrowser } from '@angular/common';
import {
  afterNextRender,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  Injector,
  PLATFORM_ID,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { type InboxMail, Messages, Sentence } from 'ui';

import { dayAndTime } from '../complaints/words';
import { Account } from '../core/account';
import { Refused } from '../core/api';
import { inWords, pick, sixDigits } from '../core/typed';
import { T, Tx, injectWords } from '../words/t';

/** How many emails the test mailbox shows. */
const SHOWN = 5;

/**
 * On the account page: an email address, if the shopper wants one. It is added with a code emailed to it, and from then
 * on what the shop texts them goes there too, with a copy of a complaint they make; "Remove" stops it. The codes that
 * sign in or confirm an order never go by email. The test shop shows its emails in a test mailbox instead of sending
 * them.
 */
@Component({
  selector: 'shop-email',
  imports: [T, Tx, Sentence],
  template: `
    @let me = account.me();
    @if (me) {
      <div class="two">
        <section class="panel" aria-labelledby="email-h" animate.enter="rise">
          <h2 #heading class="h" id="email-h" tabindex="-1">{{ 'Email' | t }}</h2>
          @if (view() === 'code') {
            <form class="step" novalidate (submit)="$event.preventDefault(); keep()">
              <p>
                <ui-t [text]="'We emailed a code to {0}.' | t"><ng-template><b class="address">{{ sentTo() }}</b></ng-template></ui-t>
                <button class="lk" type="button" (click)="toAddress()">{{ 'Change address' | t }}</button>
              </p>
              <div class="field">
                <label class="l" for="email-code">{{ 'The code from the email' | t }}</label>
                <input
                  #codeBox
                  id="email-code"
                  class="field-in code"
                  inputmode="numeric"
                  autocomplete="one-time-code"
                  [placeholder]="'6 digits' | t"
                  [value]="code()"
                  (input)="typed(codeBox.value)"
                  [attr.aria-invalid]="error() ? true : null"
                  aria-describedby="email-code-error"
                />
              </div>
              <p class="err" id="email-code-error" role="status">{{ error() | tx }}</p>
              <button class="btn p" [disabled]="busy()">{{ 'Add this address' | t }}</button>
              <p class="again">
                @if (wait(); as left) {
                  <span class="m">{{ 'You can ask for a new code in {left}.' | t: { left: (left | tx) } }}</span>
                } @else {
                  <button class="lk" type="button" [disabled]="busy()" (click)="send(true)">{{ 'Send a new code' | t }}</button>
                }
              </p>
            </form>
          } @else if (view() === 'kept' && me.email) {
            <div class="step">
              <p><ui-t [text]="'We email you a copy of our texts at {0}.' | t"><ng-template><b class="address">{{ me.email }}</b></ng-template></ui-t></p>
              <div class="row">
                <button class="btn" type="button" [disabled]="busy()" (click)="remove(me.email)">{{ 'Remove' | t }}</button>
                <button class="lk" type="button" [disabled]="busy()" (click)="toAddress()">{{ 'Use another address' | t }}</button>
              </div>
              <p class="err" role="status">{{ error() | tx }}</p>
              <p class="m small">{{ me.emailNotice | tx }}</p>
            </div>
          } @else {
            <form class="step" novalidate (submit)="$event.preventDefault(); send()">
              <p>{{ 'Add an email address if you like, to keep a copy of every text we send you.' | t }}</p>
              <div class="field">
                <label class="l" for="email">{{ 'Email address' | t }}</label>
                <input
                  #addressBox
                  id="email"
                  class="field-in"
                  type="email"
                  autocomplete="email"
                  [placeholder]="'name@example.com' | t"
                  [value]="address()"
                  (input)="address.set(addressBox.value)"
                  [attr.aria-invalid]="error() ? true : null"
                  aria-describedby="email-error email-notice"
                />
              </div>
              <p class="err" id="email-error" role="status">{{ error() | tx }}</p>
              <button class="btn p" [disabled]="busy()">{{ 'Send code' | t }}</button>
              @if (me.email) {
                <button class="lk" type="button" (click)="cancel()">{{ 'Keep {email}' | t: { email: me.email } }}</button>
              }
              <p class="m small" id="email-notice">{{ me.emailNotice | tx }}</p>
            </form>
          }
        </section>
        @if (me.testInbox && mailFor()) {
          <aside class="panel inbox" aria-labelledby="mailbox-h" animate.enter="rise">
            <h2 class="h" id="mailbox-h">{{ 'Test mailbox' | t }}</h2>
            <p class="m small">{{ 'This test shop does not send emails yet. It shows them here instead.' | t }}</p>
            @if (view() === 'code') {
              @if (mails()[0]; as mail) {
                <p class="text">{{ mail.body }}</p>
                @if (codeIn(mail); as found) {
                  <button class="btn s" type="button" [disabled]="busy()" (click)="use(found)">{{ 'Use this code' | t }}</button>
                }
              } @else {
                <p class="m">{{ 'No email yet.' | t }}</p>
              }
            } @else {
              @for (mail of mails(); track $index; let first = $first) {
                <details [open]="first">
                  <summary>
                    <b>{{ mail.subject }}</b><span class="m"><span class="unseen">,</span> {{ when(mail.at) | tx }}</span>
                  </summary>
                  <p class="text">{{ mail.body }}</p>
                </details>
              } @empty {
                <p class="m">{{ 'No email yet.' | t }}</p>
              }
            }
          </aside>
        }
      </div>
    }
  `,
  styles: `
    :host {
      display: block;
    }
    .two {
      display: flex;
      flex-wrap: wrap;
      gap: 20px;
      align-items: start;
    }
    .panel {
      width: min(100%, 440px);
    }
    .inbox {
      width: min(100%, 360px);
      border-style: dashed;
      border-color: var(--bold);
    }
    .h {
      margin: 0;
    }
    .step,
    .inbox > * + * {
      margin-top: 16px;
    }
    .step > * + * {
      margin-top: 16px;
    }
    /* an empty message takes no room, but is there, so that what comes into it is read out */
    .step > .err:empty {
      margin-top: 0;
    }
    .field {
      display: grid;
      gap: 6px;
    }
    .code {
      height: 56px;
      font-size: 24px;
      font-weight: 600;
      letter-spacing: 0.25em;
      font-variant-numeric: tabular-nums;
    }
    .code::placeholder {
      font-size: 16px;
      font-weight: 400;
      letter-spacing: normal;
    }
    .step .btn.p {
      width: 100%;
    }
    .row {
      display: flex;
      flex-wrap: wrap;
      gap: 12px 20px;
      align-items: center;
    }
    .address {
      overflow-wrap: anywhere;
    }
    .small {
      font-size: 14px;
      line-height: 20px;
    }
    .again {
      min-height: var(--tap);
      display: flex;
      align-items: center;
    }
    .text {
      padding: 12px;
      border-radius: var(--radius);
      background: var(--s1);
      overflow-wrap: anywhere;
      white-space: pre-line;
    }
    details + details {
      margin-top: 8px;
    }
    summary {
      min-height: var(--tap);
      padding-block: 10px;
      cursor: pointer;
      overflow-wrap: anywhere;
    }
    .rise {
      animation: rise var(--t-move) var(--ease);
    }
  `,
})
export class EmailBox {
  private readonly words = injectWords();

  protected readonly account = inject(Account);
  private readonly messages = inject(Messages);
  private readonly injector = inject(Injector);
  private readonly browser = isPlatformBrowser(inject(PLATFORM_ID));
  private readonly heading = viewChild<ElementRef<HTMLElement>>('heading');
  private readonly addressBox = viewChild<ElementRef<HTMLInputElement>>('addressBox');
  private readonly codeBox = viewChild<ElementRef<HTMLInputElement>>('codeBox');

  /** "address" while another address is typed in place of the account's; null shows what the account has. */
  private readonly step = signal<'address' | 'code' | null>(null);
  protected readonly view = computed(() => {
    const step = this.step();
    if (step === 'code') return 'code';
    return this.account.me()?.email && step !== 'address' ? 'kept' : 'address';
  });

  /** The address as it was typed. The server reads it without spaces around it, in small letters. */
  protected readonly address = signal('');
  protected readonly code = signal('');
  protected readonly busy = signal(false);
  protected readonly error = signal('');

  /** The address the code went to, as the server read it. */
  protected readonly sentTo = signal('');

  /** The emails to the address the code went to, or else to the account's address, newest first. */
  protected readonly mailFor = computed(() => (this.view() === 'code' ? this.sentTo() : this.account.me()?.email) ?? '');
  protected readonly mails = signal<InboxMail[]>([]);
  /** Counts the times the mailbox is to be read again, for an email that went to the same address. */
  private readonly fresh = signal(0);
  private reading = 0;

  /** When a new code can be asked for. */
  private readonly until = signal(0);
  private readonly now = signal(0);
  private timer?: ReturnType<typeof setInterval>;
  protected readonly wait = computed(() => {
    const seconds = Math.ceil((this.until() - this.now()) / 1000);
    return seconds > 0 ? inWords(seconds) : '';
  });

  /** The code that was tried last, so that the same one is not sent again by itself. */
  private tried = '';

  constructor() {
    inject(DestroyRef).onDestroy(() => clearInterval(this.timer));
    // the account is asked again whenever the page is back in view, and the mailbox with it
    effect(() => {
      const me = this.account.me();
      const to = this.mailFor();
      this.fresh();
      untracked(() => void this.read(me?.testInbox ? to : ''));
    });
  }

  /** Emails a code to the address; "again" when the person asks for a new one. */
  protected async send(again = false): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    try {
      const sent = await this.account.emailCode(again ? this.sentTo() : this.address());
      this.sentTo.set(sent.email);
      this.now.set(Date.now());
      this.until.set(Date.now() + sent.again * 1000);
      this.tick();
      this.code.set('');
      this.tried = '';
      if (again) this.messages.say(this.words.t('A new code is on its way.'));
      this.step.set('code');
      this.fresh.update((n) => n + 1);
      this.after(() => this.codeBox()?.nativeElement.focus());
    } catch (e) {
      this.refuse(e, again ? this.codeBox() : this.addressBox());
    } finally {
      this.busy.set(false);
    }
  }

  /** A code that is typed or filled in by the phone is tried as soon as it has its six digits. */
  protected typed(value: string): void {
    this.code.set(value);
    const six = sixDigits(value);
    if (six && six !== this.tried) void this.keep();
  }

  protected use(code: string): void {
    this.code.set(code);
    void this.keep();
  }

  protected async keep(): Promise<void> {
    if (this.busy()) return;
    this.tried = sixDigits(this.code());
    this.busy.set(true);
    this.error.set('');
    try {
      await this.account.keepEmail(this.sentTo(), this.code());
      this.messages.say(this.words.t('Your email address is added. From now on we email you a copy of our texts.'));
      this.start();
      this.after(() => this.heading()?.nativeElement.focus());
    } catch (e) {
      this.refuse(e, this.codeBox());
    } finally {
      this.busy.set(false);
    }
  }

  protected async remove(email: string): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    try {
      await this.account.removeEmail(email);
      // another tab may have put a new address in its place meanwhile: that one stays
      this.messages.say(
        this.account.me()?.email
          ? this.words.t('That address was not on your account any more.')
          : this.words.t('The address is removed. No more emails go to it.'),
      );
      this.start();
      this.after(() => this.heading()?.nativeElement.focus());
    } catch (e) {
      this.refuse(e);
    } finally {
      this.busy.set(false);
    }
  }

  protected toAddress(): void {
    this.error.set('');
    this.step.set('address');
    this.after(() => pick(this.addressBox()));
  }

  /** Back to the address the account has. */
  protected cancel(): void {
    this.start();
    this.after(() => this.heading()?.nativeElement.focus());
  }

  protected codeIn(mail: InboxMail): string {
    return /\b\d{6}\b/.exec(mail.body)?.[0] ?? '';
  }

  protected when(at: string): string {
    return dayAndTime(at);
  }

  /** Back to the start, for the next time: nothing of the address or the code stays on the page. */
  private start(): void {
    this.step.set(null);
    this.address.set('');
    this.code.set('');
    this.sentTo.set('');
    this.error.set('');
    this.until.set(0);
  }

  private async read(to: string): Promise<void> {
    const reading = ++this.reading;
    if (!this.browser || !to) {
      this.mails.set([]);
      return;
    }
    let mails: InboxMail[] = [];
    try {
      mails = (await this.account.mailbox(to)).mails.slice(0, SHOWN);
    } catch {
      // nothing to show; the next look asks again
    }
    if (reading === this.reading) this.mails.set(mails);
  }

  private refuse(e: unknown, box?: ElementRef<HTMLInputElement>): void {
    this.error.set(e instanceof Refused ? e.message : this.words.t('That did not work. Please try again.'));
    if (box) this.after(() => pick(box));
  }

  /** Counts down to the moment a new code can be asked for. */
  private tick(): void {
    if (!this.browser || this.timer) return;
    this.timer = setInterval(() => {
      this.now.set(Date.now());
      if (this.now() >= this.until()) {
        clearInterval(this.timer);
        this.timer = undefined;
      }
    }, 1000);
  }

  private after(run: () => void): void {
    afterNextRender({ write: run }, { injector: this.injector });
  }
}
