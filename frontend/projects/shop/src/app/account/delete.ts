import { isPlatformBrowser } from '@angular/common';
import {
  afterNextRender,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  inject,
  Injector,
  PLATFORM_ID,
  signal,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { type InboxText, Messages, Sentence } from 'ui';

import { Account } from '../core/account';
import { Refused } from '../core/api';
import { inWords, pick } from '../core/typed';
import { T, Tx, injectWords } from '../words/t';

type View = 'wait' | 'failed' | 'guest' | 'ready' | 'code' | 'gone';

/**
 * Deleting the account, as the privacy page promises. The page says what goes, and what the shop keeps all the same and
 * why. While an order is on its way, or a return or a complaint is not over, it says so, and the account waits. Deleting
 * asks for the code that signs in, texted to the phone, so that only the person with the phone can do it; and it
 * happens only when they press the button, not as soon as the code is typed.
 */
@Component({
  selector: 'shop-delete',
  imports: [RouterLink, T, Sentence, Tx],
  template: `
    <div class="in page">
      <h1 #heading class="d" tabindex="-1">
        {{ view() === 'gone' ? ('Your account is deleted' | t) : ('Delete your account' | t) }}
      </h1>
      @switch (view()) {
        @case ('wait') {
          <p class="m wait">{{ 'One moment…' | t }}</p>
        }
        @case ('failed') {
          <section class="panel" animate.enter="rise">
            <p class="err" role="status">{{ error() | tx }}</p>
            <button class="btn" type="button" (click)="load()">{{ 'Try again' | t }}</button>
          </section>
        }
        @case ('guest') {
          <section class="panel" animate.enter="rise">
            <p>{{ 'Please sign in first: your account is kept with your mobile number.' | t }}</p>
            <a class="btn p" routerLink="/account">{{ 'Sign in' | t }}</a>
          </section>
        }
        @case ('gone') {
          <section class="panel" animate.enter="rise">
            <p>
              {{ 'You are signed out on all your devices. Your mobile number can make a new account at any time, which starts empty.' | t }}
            </p>
            @if (kept(); as count) {
              <p>
                {{ count === 1 ? ('Your order stays for the law only, set apart: nobody sees it in the shop any more.' | t) : ('Your {count} orders stay for the law only, set apart: nobody sees them in the shop any more.' | t: { count }) }}
              </p>
            }
            <h2 class="h">{{ 'What we keep all the same' | t }}</h2>
            <ul class="stays">
              @for (stay of stays(); track $index) {
                <li>{{ stay | tx }}</li>
              }
            </ul>
            <a class="btn p" routerLink="/">{{ 'Back to the shop' | t }}</a>
          </section>
        }
        @default {
          <div class="two">
            <section class="panel" animate.enter="rise">
              @if (notYet(); as words) {
                <div class="not-yet" role="status">
                  <p>{{ words | tx }}</p>
                  <div class="chips">
                    <a class="chip" routerLink="/orders">{{ 'Your orders' | t }}</a>
                    <a class="chip" routerLink="/complaints">{{ 'Your complaints' | t }}</a>
                  </div>
                </div>
              }
              <h2 class="h">{{ 'What goes' | t }}</h2>
              <ul class="stays">
                <li>{{ 'Your account: your mobile number, your email address and what you agreed to.' | t }}</li>
                <li>{{ 'Your cart, your wishlist and its link if you shared it, and your alerts.' | t }}</li>
                <li>{{ 'Your complaints, once they are closed.' | t }}</li>
                <li>{{ 'The texts and emails we sent you.' | t }}</li>
                <li>{{ 'You are signed out on all your devices. This cannot be undone.' | t }}</li>
              </ul>
              <h2 class="h">{{ 'What we keep all the same' | t }}</h2>
              <ul class="stays">
                @for (stay of stays(); track $index) {
                  <li>{{ stay | tx }}</li>
                }
              </ul>
              <p class="m small">
                <ui-t [text]="'Want a copy first? {0}.' | t"><ng-template><a class="lk" routerLink="/account">{{ 'Download it on your account page' | t }}</a></ng-template></ui-t>
              </p>
              @if (!notYet()) {
                @if (view() === 'code') {
                  <form class="step" novalidate (submit)="$event.preventDefault(); remove()">
                    <p>
                      <ui-t [text]="'We texted a code to {0}. The text calls it your sign-in code. Type it here to delete your account.' | t"><ng-template><b>{{ sentTo() }}</b></ng-template></ui-t>
                    </p>
                    <div class="field">
                      <label class="l" for="code">{{ 'The code from the text' | t }}</label>
                      <input
                        #codeBox
                        id="code"
                        class="field-in code"
                        inputmode="numeric"
                        autocomplete="one-time-code"
                        [placeholder]="'6 digits' | t"
                        [value]="code()"
                        (input)="code.set(codeBox.value)"
                        [attr.aria-invalid]="error() ? true : null"
                        aria-describedby="code-error"
                      />
                    </div>
                    <p class="err" id="code-error" role="status">{{ error() | tx }}</p>
                    <button class="btn del" [disabled]="busy()">{{ 'Delete my account' | t }}</button>
                    <p class="again">
                      @if (wait(); as left) {
                        <span class="m">{{ 'You can ask for a new code in {left}.' | t: { left: (left | tx) } }}</span>
                      } @else {
                        <button class="lk" type="button" [disabled]="busy()" (click)="ask(true)">
                          {{ 'Send a new code' | t }}
                        </button>
                      }
                    </p>
                  </form>
                } @else {
                  <p class="err" role="status">{{ error() | tx }}</p>
                  <button class="btn del" type="button" [disabled]="busy()" (click)="ask()">
                    {{ 'Text me a code to delete' | t }}
                  </button>
                }
              }
            </section>
            @if (view() === 'code' && account.me()?.testInbox) {
              <aside class="panel inbox" aria-labelledby="inbox" animate.enter="rise">
                <h2 class="h" id="inbox">{{ 'Test inbox' | t }}</h2>
                <p class="m small">{{ 'This test shop does not send texts yet. It shows them here instead.' | t }}</p>
                @if (texts()[0]; as text) {
                  <p class="text">{{ text.body }}</p>
                  @if (codeIn(text); as found) {
                    <button class="btn s" type="button" [disabled]="busy()" (click)="code.set(found)">
                      {{ 'Use this code' | t }}
                    </button>
                  }
                } @else {
                  <p class="m">{{ 'No text yet.' | t }}</p>
                }
              </aside>
            }
          </div>
        }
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
    .two {
      display: flex;
      flex-wrap: wrap;
      gap: 20px;
      align-items: start;
    }
    .panel {
      width: min(100%, 560px);
      display: flex;
      flex-direction: column;
      align-items: flex-start;
    }
    .inbox {
      width: min(100%, 360px);
      border-style: dashed;
      border-color: var(--bold);
    }
    .panel > * + *,
    .step > * + * {
      margin-top: 16px;
    }
    /* an empty message takes no room, but is there, so that what comes into it is read out */
    .panel > .err:empty,
    .step > .err:empty {
      margin-top: 0;
    }
    .step {
      align-self: stretch;
    }
    .not-yet {
      align-self: stretch;
      padding: 12px 16px;
      border-left: 4px solid var(--bold);
      border-radius: var(--radius);
      background: var(--s1);
    }
    .not-yet .chips {
      margin-top: 12px;
    }
    .stays {
      display: grid;
      gap: 8px;
      padding-left: 20px;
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
    /* the one button that deletes: in the colour of mistakes, so that it is not pressed by habit */
    .btn.del {
      background: var(--sig);
      border-color: transparent;
      color: var(--s2);
    }
    .step .btn.del {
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
    .rise {
      animation: rise var(--t-move) var(--ease);
    }
    .wait {
      animation: wait 0.6s 0.3s ease-in-out infinite alternate both;
    }
  `,
})
export class DeleteScreen {
  private readonly words = injectWords();

  protected readonly account = inject(Account);
  private readonly messages = inject(Messages);
  private readonly injector = inject(Injector);
  private readonly browser = isPlatformBrowser(inject(PLATFORM_ID));
  private readonly heading = viewChild.required<ElementRef<HTMLElement>>('heading');
  private readonly codeBox = viewChild<ElementRef<HTMLInputElement>>('codeBox');

  protected readonly view = signal<View>('wait');
  /** What is still under way, when something is: the account can be deleted once it is over. */
  protected readonly notYet = signal('');
  /** What the shop keeps all the same, and why. */
  protected readonly stays = signal<string[]>([]);
  /** How many orders stay for the law, once the account is deleted. */
  protected readonly kept = signal(0);
  /** The number the code went to, as the server shows it. */
  protected readonly sentTo = signal('');
  protected readonly code = signal('');
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly texts = signal<InboxText[]>([]);

  /** When a new code can be asked for. */
  private readonly until = signal(0);
  private readonly now = signal(0);
  private timer?: ReturnType<typeof setInterval>;
  protected readonly wait = computed(() => {
    const seconds = Math.ceil((this.until() - this.now()) / 1000);
    return seconds > 0 ? inWords(seconds) : '';
  });

  constructor() {
    inject(DestroyRef).onDestroy(() => clearInterval(this.timer));
    // only the browser knows who is shopping: a page made on the server says "One moment"
    if (this.browser) void this.load();
  }

  /** Asks the server what deleting the account does now. */
  protected async load(): Promise<void> {
    this.view.set('wait');
    this.error.set('');
    try {
      const now = await this.account.deleting();
      this.notYet.set(now.notYet ?? '');
      this.stays.set(now.stays);
      this.view.set('ready');
    } catch (e) {
      if (e instanceof Refused && e.status === 422) {
        this.view.set('guest');
        return;
      }
      this.error.set(e instanceof Refused ? e.message : this.words.t('That did not work. Please try again.'));
      this.view.set('failed');
    }
  }

  /** Texts the code that deletes the account; "again" when the person asks for a new one. */
  protected async ask(again = false): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    try {
      const sent = await this.account.deleteCode();
      this.sentTo.set(sent.phone);
      this.now.set(Date.now());
      this.until.set(Date.now() + sent.again * 1000);
      this.tick();
      this.code.set('');
      this.texts.set([]);
      if (again) this.messages.say(this.words.t('A new code is on its way.'));
      this.view.set('code');
      this.after(() => this.codeBox()?.nativeElement.focus());
      await this.readInbox();
    } catch (e) {
      this.refuse(e, this.codeBox());
    } finally {
      this.busy.set(false);
    }
  }

  /** Deletes the account when the code is right. */
  protected async remove(): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    try {
      const gone = await this.account.delete(this.code());
      clearInterval(this.timer);
      this.kept.set(gone.kept);
      this.code.set('');
      this.texts.set([]);
      this.view.set('gone');
      this.messages.say(this.words.t('Your account is deleted.'));
      this.after(() => this.heading().nativeElement.focus());
    } catch (e) {
      this.refuse(e, this.codeBox());
    } finally {
      this.busy.set(false);
    }
  }

  protected codeIn(text: InboxText): string {
    return /\b\d{6}\b/.exec(text.body)?.[0] ?? '';
  }

  private async readInbox(): Promise<void> {
    const me = this.account.me();
    if (!me?.testInbox || !me.phone) return;
    try {
      this.texts.set((await this.account.inbox(me.phone)).texts);
    } catch {
      this.texts.set([]);
    }
  }

  private refuse(e: unknown, box?: ElementRef<HTMLInputElement>): void {
    this.error.set(e instanceof Refused ? e.message : this.words.t('That did not work. Please try again.'));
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
