import { isPlatformBrowser } from '@angular/common';
import {
  afterNextRender,
  Component,
  effect,
  inject,
  Injector,
  input,
  PLATFORM_ID,
  signal,
  untracked,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { type ComplaintPage, Icon, type Shopper, Sentence } from 'ui';

import { Account } from '../core/account';
import { Refused } from '../core/api';
import { Complaints } from '../core/complaints';
import { Wrong } from '../core/orders';
import { Shop } from '../core/shop';
import { ABOUT, dayAndTime, dayOf, PROGRESS } from './words';
import { T, Tx, injectWords } from '../words/t';

/** As long as the server takes. */
const LONGEST = 2000;

/**
 * One complaint: where it is, with the deadlines of the shop, and everything written, by the shopper and by the shop.
 * The shop speaks as one: who of the staff answered stays in the admin. While it is open, the shopper adds to it here.
 * Only the browser asks: the page from the server waits for it.
 */
@Component({
  selector: 'shop-complaint',
  imports: [RouterLink, Icon, T, Sentence, Tx],
  template: `
    @let c = complaint();
    <div class="in page">
      <a class="lk back" routerLink="/complaints"><ui-icon name="back" />{{ 'Your complaints' | t }}</a>
      <h1 class="d" tabindex="-1"><ui-t [text]="'Complaint {0}' | t"><ng-template><span class="number">{{ c?.number ?? number() }}</span></ng-template></ui-t></h1>
      @if (!c) {
        @if (guest()) {
          <div class="panel lone" animate.enter="rise">
            <p class="h">{{ 'Please sign in first.' | t }}</p>
            <p class="m">{{ 'Your complaints are kept with your mobile number.' | t }}</p>
            <a class="btn p" routerLink="/account">{{ 'Sign in' | t }}</a>
          </div>
        } @else if (missing()) {
          <div class="panel lone" animate.enter="rise">
            <p class="h">{{ 'We cannot find this complaint.' | t }}</p>
            <p class="m">{{ 'It is not one of the complaints of this account.' | t }}</p>
            <a class="btn p" routerLink="/complaints">{{ 'See your complaints' | t }}</a>
          </div>
        } @else if (failed(); as f) {
          <div class="panel lone" animate.enter="rise">
            <p class="err" role="status">{{ f | tx }}</p>
            <button class="btn" type="button" (click)="load()">{{ 'Try again' | t }}</button>
          </div>
        } @else {
          <p class="m wait">{{ 'One moment…' | t }}</p>
        }
      } @else {
        <section class="panel state" aria-labelledby="state" animate.enter="rise">
          <h2 class="h" id="state">{{ PROGRESS[c.state] | tx }}</h2>
          @switch (c.state) {
            @case ('NEW') {
              <p>
                <ui-t [text]="'A person answers you by {0}, and we resolve it by {1}. We text you when we answer.' | t"><ng-template><b>{{ dayAndTime(c.answerBy) | tx }}</b></ng-template><ng-template><b>{{ dayOf(c.resolveBy) | tx }}</b></ng-template></ui-t>
              </p>
            }
            @case ('ANSWERED') {
              <p>
                <ui-t [text]="'We resolve it by {0}, and text you when it is done. When you have more to tell us, write it below.' | t"><ng-template><b>{{ dayOf(c.resolveBy) | tx }}</b></ng-template></ui-t>
              </p>
            }
            @case ('CLOSED') {
              <p>
                @if (c.closedAt; as at) {
                  {{ 'Resolved on {dayOf}.' | t: { dayOf: dayOf(at) } }}
                }
                <ui-t [text]="'When something is still wrong, please {0}.' | t"><ng-template><a class="lk" routerLink="/complaints/new">{{ 'make a new complaint' | t }}</a></ng-template></ui-t>
              </p>
            }
          }
          <dl class="facts">
            <div>
              <dt>{{ 'About' | t }}</dt>
              <dd>{{ ABOUT[c.about] | tx }}</dd>
            </div>
            @if (c.order; as o) {
              <div>
                <dt>{{ 'Order' | t }}</dt>
                <dd><a class="lk" [routerLink]="['/orders', o]">{{ o }}</a></dd>
              </div>
            }
            <div>
              <dt>{{ 'Made' | t }}</dt>
              <dd>{{ dayAndTime(c.madeAt) | tx }}</dd>
            </div>
          </dl>
        </section>

        <section class="panel talk" aria-labelledby="written" animate.enter="rise">
          <h2 class="h" id="written">{{ 'What was written' | t }}</h2>
          <ol class="notes">
            @for (m of c.messages; track $index) {
              <li [class.shop]="m.fromShop">
                <p class="who">
                  <b>{{ m.fromShop ? shopName() : ('You' | t) }}</b>
                  <span class="m small">{{ dayAndTime(m.at) | tx }}</span>
                </p>
                <p class="body">{{ m.body }}</p>
              </li>
            }
          </ol>
          @if (c.state !== 'CLOSED') {
            <form class="form" novalidate (submit)="$event.preventDefault(); send()">
              <div class="field">
                <label class="l" for="complaint-reply">{{ 'Add to your complaint' | t }}</label>
                <textarea
                  #more
                  id="complaint-reply"
                  class="field-in words"
                  rows="3"
                  [attr.maxlength]="LONGEST"
                  [value]="reply()"
                  (input)="reply.set(more.value)"
                  [attr.aria-invalid]="said() ? true : null"
                  aria-describedby="complaint-reply-said"
                ></textarea>
                <p class="err said" id="complaint-reply-said">{{ said() | tx }}</p>
              </div>
              <button class="btn p" type="submit" [disabled]="busy()">{{ 'Send' | t }}</button>
            </form>
          }
          @if (sent()) {
            <p class="m" role="status">{{ 'Sent. A person reads it with your complaint.' | t }}</p>
          }
          @if (wrong(); as w) {
            <p class="err" role="status">{{ w | tx }}</p>
          }
        </section>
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
    h2,
    p {
      margin: 0;
    }
    .number {
      font-variant-numeric: tabular-nums;
      letter-spacing: 0.02em;
    }
    .lone {
      display: grid;
      gap: 12px;
      justify-items: start;
      width: min(100%, 480px);
    }
    .state,
    .talk {
      display: grid;
      gap: 12px;
      align-content: start;
    }
    .facts {
      display: grid;
      gap: 6px;
      margin: 4px 0 0;
    }
    .facts div {
      display: grid;
      grid-template-columns: 6em 1fr;
      gap: 0 16px;
      align-items: baseline;
    }
    dt {
      color: var(--mut);
    }
    dd {
      margin: 0;
    }
    .notes {
      list-style: none;
      margin: 0;
      padding: 0;
      display: grid;
      gap: 12px;
    }
    .notes li {
      display: grid;
      gap: 4px;
      padding: 12px 16px;
      border-radius: var(--radius);
      border: 1px solid var(--line);
    }
    .notes li.shop {
      background: var(--s1);
      border-color: transparent;
    }
    .who {
      display: flex;
      flex-wrap: wrap;
      align-items: baseline;
      gap: 0 10px;
    }
    .body {
      white-space: pre-line;
      overflow-wrap: anywhere;
    }
    .form {
      display: grid;
      gap: 12px;
      justify-items: start;
      margin-top: 4px;
    }
    .field {
      display: grid;
      gap: 6px;
      width: 100%;
    }
    .words {
      height: auto;
      min-height: 96px;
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
    .wait {
      animation: wait 0.6s 0.3s ease-in-out infinite alternate both;
    }
  `,
})
export class ComplaintScreen {
  /** From the address: /complaints/C-123456. */
  private readonly words = injectWords();

  readonly number = input.required<string>();

  protected readonly account = inject(Account);
  private readonly complaints = inject(Complaints);
  private readonly shop = inject(Shop);
  private readonly injector = inject(Injector);

  /** Null until the server has said. */
  protected readonly complaint = signal<ComplaintPage | null>(null);
  protected readonly guest = signal(false);
  protected readonly missing = signal(false);
  protected readonly failed = signal('');

  protected readonly reply = signal('');
  protected readonly busy = signal(false);
  protected readonly sent = signal(false);
  /** What the server said of the words. */
  protected readonly said = signal('');
  protected readonly wrong = signal('');

  protected readonly PROGRESS = PROGRESS;
  protected readonly LONGEST = LONGEST;
  protected readonly ABOUT = ABOUT;
  protected readonly dayOf = dayOf;
  protected readonly dayAndTime = dayAndTime;

  /** Each load is its own: an answer to an older question does not overwrite a newer one. */
  private asked = 0;

  constructor() {
    if (!isPlatformBrowser(inject(PLATFORM_ID))) return;
    // another complaint in the address is another page
    effect(() => {
      this.number();
      untracked(() => {
        this.complaint.set(null);
        this.missing.set(false);
        this.guest.set(false);
        void this.load();
      });
    });
    // signed in or out in another tab, or the tab seen again: it is asked for afresh, as the account sees it
    let before: Shopper | null = null;
    effect(() => {
      const me = this.account.me();
      if (before && me && me !== before) untracked(() => void this.load());
      before = me;
    });
  }

  /** The shop speaks as one, by its name. */
  protected shopName(): string {
    return this.shop.info()?.name ?? this.words.t('The shop');
  }

  protected async load(): Promise<void> {
    const mine = ++this.asked;
    this.failed.set('');
    try {
      const complaint = await this.complaints.one(this.number());
      if (mine !== this.asked) return;
      this.guest.set(false);
      this.missing.set(false);
      this.complaint.set(complaint);
    } catch (e) {
      if (mine !== this.asked) return;
      if (e instanceof Wrong && e.fields['phone']) {
        this.complaint.set(null);
        this.guest.set(true);
      } else if (e instanceof Refused && e.status === 404) {
        this.complaint.set(null);
        this.missing.set(true);
      } else if (!this.complaint()) {
        this.failed.set(e instanceof Refused ? e.message : this.words.t('That did not work. Please try again.'));
      }
    }
  }

  protected async send(): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.said.set('');
    this.wrong.set('');
    this.sent.set(false);
    try {
      const page = await this.complaints.write(this.number(), this.reply());
      ++this.asked;
      this.complaint.set(page);
      this.reply.set('');
      this.sent.set(true);
    } catch (e) {
      const words = e instanceof Wrong ? e.fields['words'] : undefined;
      if (words) {
        this.said.set(words);
        afterNextRender(() => document.getElementById('complaint-reply')?.focus(), { injector: this.injector });
        // closed meanwhile: it is shown as it is now, and the message stays in sight
        await this.load();
        if (this.complaint()?.state === 'CLOSED') {
          this.wrong.set(words);
          this.said.set('');
        }
      } else {
        this.wrong.set(e instanceof Refused ? e.message : this.words.t('That did not work. Please try again.'));
      }
    } finally {
      this.busy.set(false);
    }
  }
}
