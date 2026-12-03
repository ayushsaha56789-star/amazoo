import { isPlatformBrowser, Location } from '@angular/common';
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
  viewChild,
} from '@angular/core';
import { Title } from '@angular/platform-browser';
import { RouterLink } from '@angular/router';
import { Icon, type InboxText, Messages } from 'ui';

import { AlertList } from '../alerts/list';
import { Account } from '../core/account';
import { Refused } from '../core/api';
import { Pages } from '../core/pages';
import { Shop } from '../core/shop';

/** A code works for 10 minutes; one asked for a moment ago is still good when the number comes again. */
const GOOD_FOR = 9 * 60_000;

/**
 * Signing in with a code texted to the phone: the number, then the code, which the phone offers to fill in by itself.
 * Signed in, the page is the account, with signing out.
 */
@Component({
  selector: 'shop-account',
  imports: [RouterLink, Icon, AlertList],
  template: `
    <div class="in page">
      <h1 #heading class="d" tabindex="-1">{{ title() }}</h1>
      @let me = account.me();
      @if (!me) {
        <p class="m wait">One moment…</p>
      } @else if (me.phone) {
        <section class="panel who" animate.enter="rise">
          <span class="face" aria-hidden="true"><ui-icon name="person" /></span>
          <p>
            <span class="m">Signed in with</span><br />
            <b class="h">{{ me.phone }}</b>
          </p>
        </section>
        <div class="chips" animate.enter="rise">
          <a class="chip" routerLink="/orders"><ui-icon name="box" />Your orders</a>
          <a class="chip" routerLink="/wishlist"><ui-icon name="heart" />Your wishlist</a>
        </div>
        <shop-alert-list />
        <section class="out" animate.enter="rise">
          <button class="btn" type="button" [disabled]="busy()" (click)="signOut(false)">Sign out</button>
          <div>
            <button class="lk" type="button" [disabled]="busy()" (click)="signOut(true)">
              Sign out on all your devices
            </button>
            <p class="m small">For a phone or computer you do not have any more, or one that others use too.</p>
          </div>
          <p class="err" role="status">{{ error() }}</p>
        </section>
      } @else if (step() === 'phone') {
        <form class="panel step" novalidate animate.enter="rise" (submit)="$event.preventDefault(); ask()">
          <p>Type your mobile number. We text you a code to sign in, so there is no password to remember.</p>
          <div class="field">
            <label class="l" for="phone">Mobile number</label>
            <div class="tel">
              <span aria-hidden="true">+91</span>
              <input
                #phoneBox
                id="phone"
                class="field-in"
                type="tel"
                autocomplete="tel-national"
                placeholder="98765 43210"
                [value]="phone()"
                (input)="phone.set(phoneBox.value)"
                [attr.aria-invalid]="error() ? true : null"
                aria-describedby="phone-error phone-notice"
              />
            </div>
          </div>
          <p class="err" id="phone-error" role="status">{{ error() }}</p>
          <button class="btn p" [disabled]="busy()">Send code</button>
          <p class="m small" id="phone-notice">{{ me.notice }}</p>
        </form>
      } @else {
        <div class="two">
          <form class="panel step" novalidate animate.enter="rise" (submit)="$event.preventDefault(); enter()">
            <p>
              We texted a code to <b>{{ sentTo() }}</b>.
              <button class="lk" type="button" (click)="toPhone()">Change number</button>
            </p>
            <div class="field">
              <label class="l" for="code">The code from the text</label>
              <input
                #codeBox
                id="code"
                class="field-in code"
                inputmode="numeric"
                autocomplete="one-time-code"
                placeholder="6 digits"
                [value]="code()"
                (input)="typed(codeBox.value)"
                [attr.aria-invalid]="error() ? true : null"
                aria-describedby="code-error"
              />
            </div>
            <p class="err" id="code-error" role="status">{{ error() }}</p>
            <button class="btn p" [disabled]="busy()">Sign in</button>
            <p class="again">
              @if (wait(); as left) {
                <span class="m">You can ask for a new code in {{ left }}.</span>
              } @else {
                <button class="lk" type="button" [disabled]="busy()" (click)="ask(true)">Send a new code</button>
              }
            </p>
          </form>
          @if (me.testInbox) {
            <aside class="panel inbox" aria-labelledby="inbox" animate.enter="rise">
              <h2 class="h" id="inbox">Test inbox</h2>
              <p class="m small">This test shop does not send texts yet. It shows them here instead.</p>
              @if (texts()[0]; as text) {
                <p class="text">{{ text.body }}</p>
                @if (codeIn(text); as found) {
                  <button class="btn s" type="button" [disabled]="busy()" (click)="use(found)">Use this code</button>
                }
              } @else {
                <p class="m">No text yet.</p>
              }
            </aside>
          }
        </div>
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
    .panel {
      width: min(100%, 440px);
    }
    .two {
      display: flex;
      flex-wrap: wrap;
      gap: 20px;
      align-items: start;
    }
    .inbox {
      width: min(100%, 360px);
      border-style: dashed;
      border-color: var(--bold);
    }
    .step > * + *,
    .inbox > * + * {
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
    .tel {
      display: flex;
    }
    .tel span {
      display: grid;
      place-items: center;
      padding: 0 12px;
      border: 1px solid var(--bold);
      border-right: 0;
      border-radius: var(--radius) 0 0 var(--radius);
      background: var(--s3);
      font-weight: 600;
    }
    .tel input {
      border-radius: 0 var(--radius) var(--radius) 0;
      min-width: 0;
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
    }
    .who {
      display: flex;
      gap: 16px;
      align-items: center;
    }
    .face {
      width: 56px;
      height: 56px;
      border-radius: 50%;
      background: var(--s3);
      display: grid;
      place-items: center;
    }
    .face ui-icon {
      width: 28px;
      height: 28px;
    }
    .out {
      display: grid;
      gap: 12px;
      justify-items: start;
    }
    .rise {
      animation: rise var(--t-move) var(--ease);
    }
    .wait {
      animation: wait 0.6s 0.3s ease-in-out infinite alternate both;
    }
  `,
})
export class AccountScreen {
  protected readonly account = inject(Account);
  private readonly messages = inject(Messages);
  private readonly pages = inject(Pages);
  private readonly location = inject(Location);
  private readonly injector = inject(Injector);
  private readonly browser = isPlatformBrowser(inject(PLATFORM_ID));
  private readonly heading = viewChild.required<ElementRef<HTMLElement>>('heading');
  private readonly phoneBox = viewChild<ElementRef<HTMLInputElement>>('phoneBox');
  private readonly codeBox = viewChild<ElementRef<HTMLInputElement>>('codeBox');

  protected readonly title = computed(() => (this.account.signedIn() ? 'Your account' : 'Sign in'));
  protected readonly step = signal<'phone' | 'code'>('phone');
  /** The number as it was typed. The server reads it as people type numbers. */
  protected readonly phone = signal('');
  protected readonly code = signal('');
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly texts = signal<InboxText[]>([]);

  /** The number the code went to, as the server shows it, and when, and the digits that were typed for it. */
  protected readonly sentTo = signal('');
  private sentAt = 0;
  private sentDigits = '';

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
    const title = inject(Title);
    const shop = inject(Shop);
    effect(() => title.setTitle(`${this.title()} - ${shop.info()?.name ?? 'Shop'}`));
    inject(DestroyRef).onDestroy(() => clearInterval(this.timer));
  }

  /** Texts a code to the number; "again" when the person asks for a new one. */
  protected async ask(again = false): Promise<void> {
    if (this.busy()) return;
    // the same number a moment later: the code that was sent still works
    if (!again && this.sentTo() && ten(this.phone()) === this.sentDigits && Date.now() - this.sentAt < GOOD_FOR) {
      this.toCode();
      return;
    }
    this.busy.set(true);
    this.error.set('');
    try {
      const sent = await this.account.code(this.phone());
      this.sentTo.set(sent.phone);
      this.sentAt = Date.now();
      this.sentDigits = ten(this.phone());
      this.now.set(Date.now());
      this.until.set(Date.now() + sent.again * 1000);
      this.tick();
      this.code.set('');
      this.tried = '';
      this.texts.set([]);
      if (again) this.messages.say('A new code is on its way.');
      this.toCode();
      await this.readInbox();
    } catch (e) {
      this.refuse(e, again ? this.codeBox() : this.phoneBox());
    } finally {
      this.busy.set(false);
    }
  }

  /** A code that is typed or filled in by the phone signs in as soon as it has its six digits. */
  protected typed(value: string): void {
    this.code.set(value);
    const six = sixDigits(value);
    if (six && six !== this.tried) this.enter();
  }

  protected use(code: string): void {
    this.code.set(code);
    this.enter();
  }

  protected async enter(): Promise<void> {
    if (this.busy()) return;
    this.tried = sixDigits(this.code());
    this.busy.set(true);
    this.error.set('');
    try {
      const welcome = await this.account.signIn(this.phone(), this.code());
      this.messages.say(welcomed(welcome.kept));
      this.start();
      // back to where the shopping was; a page opened by itself shows the account
      if (this.pages.hasPast()) this.location.back();
      else this.after(() => this.heading().nativeElement.focus());
    } catch (e) {
      this.refuse(e, this.codeBox());
    } finally {
      this.busy.set(false);
    }
  }

  protected async signOut(everywhere: boolean): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    try {
      await this.account.signOut(everywhere);
      this.messages.say(
        everywhere
          ? 'You are signed out on all your devices.'
          : 'You are signed out. Your cart and wishlist wait in your account.',
      );
      this.start();
      this.after(() => this.heading().nativeElement.focus());
    } catch (e) {
      this.error.set(e instanceof Refused ? e.message : 'That did not work. Please try again.');
    } finally {
      this.busy.set(false);
    }
  }

  protected toPhone(): void {
    this.error.set('');
    this.step.set('phone');
    this.after(() => pick(this.phoneBox()));
  }

  protected codeIn(text: InboxText): string {
    return /\b\d{6}\b/.exec(text.body)?.[0] ?? '';
  }

  private toCode(): void {
    this.error.set('');
    this.step.set('code');
    this.after(() => this.codeBox()?.nativeElement.focus());
  }

  /** Back to the start, for the next time: nothing of the number or the code stays on the page. */
  private start(): void {
    this.step.set('phone');
    this.phone.set('');
    this.code.set('');
    this.sentTo.set('');
    this.sentDigits = '';
    this.texts.set([]);
    this.until.set(0);
  }

  private async readInbox(): Promise<void> {
    if (!this.account.me()?.testInbox) return;
    try {
      this.texts.set((await this.account.inbox(this.phone())).texts);
    } catch {
      this.texts.set([]);
    }
  }

  private refuse(e: unknown, box?: ElementRef<HTMLInputElement>): void {
    this.error.set(e instanceof Refused ? e.message : 'That did not work. Please try again.');
    this.after(() => pick(box));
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

/** Goes to a box with what is in it chosen, so that typing replaces it. */
function pick(box?: ElementRef<HTMLInputElement>): void {
  box?.nativeElement.focus();
  box?.nativeElement.select();
}

const DIGIT = /\p{Nd}/u;

/** The digits of what was typed, as 0 to 9, from any script, as the server reads them: ९८७ is 987. */
function digits(typed: string): string {
  return [...typed]
    .filter((c) => DIGIT.test(c))
    .map((c) => {
      // the digits of every script come in rows of ten, 0 first
      const at = c.codePointAt(0)!;
      let zero = at;
      while (DIGIT.test(String.fromCodePoint(zero - 1))) zero--;
      return (at - zero) % 10;
    })
    .join('');
}

/** The ten digits of a mobile number, whether +91 or 0 was typed before them or not. */
const ten = (typed: string): string => digits(typed).slice(-10);

/** Six digits and nothing else but spaces and dashes, or nothing. */
function sixDigits(typed: string): string {
  const all = digits(typed);
  return all.length === 6 && /^[\s\p{Nd}-]*$/u.test(typed) ? all : '';
}

function inWords(seconds: number): string {
  if (seconds < 60) return seconds === 1 ? '1 second' : `${seconds} seconds`;
  if (seconds < 3600) return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;
  const hours = Math.ceil(seconds / 3600);
  return hours === 1 ? '1 hour' : `${hours} hours`;
}

function welcomed(kept: number): string {
  if (!kept) return 'You are signed in.';
  return kept === 1
    ? 'You are signed in. The thing you picked is in your account now.'
    : `You are signed in. The ${kept} things you picked are in your account now.`;
}
