import {
  afterNextRender,
  afterRenderEffect,
  Component,
  computed,
  DOCUMENT,
  effect,
  type ElementRef,
  inject,
  Injector,
  input,
  linkedSignal,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { Router } from '@angular/router';
import { Icon, Messages, Sheet } from 'ui';

import { Account } from '../core/account';
import { why } from '../core/alerts';
import { Wrong } from '../core/orders';
import { Sharing } from '../core/sharing';
import { pick } from '../core/typed';
import { T, Tx, injectWords, w } from '../words/t';

/** A guest who went to sign in comes back to the sheet when that was soon: a code works 10 minutes. */
const SOON = 15 * 60_000;

/** The server could not say whether the list is shared. */
const UNSURE = w('We cannot say now whether your list is shared. Please try again.');

/** The name of a list on one line, as the server keeps it. */
const oneLine = (text: string) => text.replace(/\s+/g, ' ').trim();

/**
 * "Share this list": the owner of the wishlist makes a link, and may give the list a name. Whoever has the link sees
 * the things on the list at today's prices, never who made it. A list is shared from an account, so a guest signs in
 * first and then comes back here.
 */
@Component({
  selector: 'shop-share',
  imports: [Sheet, Icon, T, Tx],
  template: `
    @let me = account.me();
    @let state = sharing.sharing();
    @if (things() || state?.shared) {
      <button #opener class="btn s" type="button" aria-haspopup="dialog" (click)="open()">{{ 'Share this list' | t }}</button>
    }
    <ui-sheet [name]="'Share your wishlist' | t" (closed)="opened.set(false)">
      @if (!me || (me.phone && !state)) {
        @if (!error()) {
          <p class="m wait">{{ 'One moment…' | t }}</p>
        }
      } @else if (!me.phone) {
        <p>
          {{ 'A list is shared from an account. Sign in, and we make a link to your wishlist: whoever has it sees the things on your list and their prices today, never your name or your number.' | t }}
        </p>
        <p class="m">{{ 'To sign in, we text you a code. There is no password.' | t }}</p>
      } @else {
        @if (state?.shared) {
          <p class="said"><ui-icon name="tick" />{{ 'Your wishlist is shared.' | t }}</p>
          <div class="field">
            <label class="l" for="share-link">{{ 'The link' | t }}</label>
            <input
              #link
              id="share-link"
              class="field-in link"
              readonly
              [value]="sharing.link()"
              (focus)="link.select()"
              (click)="link.select()"
            />
          </div>
          <p class="m">
            {{ 'Whoever has the link sees the things on your list and their prices today, never your name or your number.' | t }}
          </p>
        } @else {
          <p>
            {{ 'We make a link to your wishlist. Whoever has it sees the things on your list and their prices today, never your name or your number.' | t }}
          </p>
          <p class="m">{{ 'You can stop sharing at any time, and then the link shows nothing any more.' | t }}</p>
        }
        <div class="field">
          <label class="l" for="share-title">{{ 'A name for the list (if you like)' | t }}</label>
          <input
            #box
            id="share-title"
            class="field-in"
            autocomplete="off"
            maxlength="40"
            [value]="title()"
            (input)="typed(box.value)"
            (keydown.enter)="enter()"
            [attr.aria-invalid]="wrong() ? true : null"
            aria-describedby="share-title-hint share-title-error"
          />
          <p class="m hint" id="share-title-hint">{{ 'Such as "Diwali gifts". Everybody with the link sees it.' | t }}</p>
          <p class="err" id="share-title-error" role="status">{{ wrong() | tx }}</p>
        </div>
      }
      <div class="acts" foot>
        @if (me && !me.phone) {
          <button class="btn p" type="button" (click)="signIn()">{{ 'Sign in with your phone' | t }}</button>
          <button class="lk" type="button" (click)="close()">{{ 'No, thank you' | t }}</button>
        } @else if (state?.shared) {
          <button class="btn p" type="button" (click)="copy()">{{ 'Copy link' | t }}</button>
          @if (canSend) {
            <button class="btn" type="button" (click)="send()">{{ 'Send in an app' | t }}</button>
          }
          @if (renamed()) {
            <button class="btn" type="button" [disabled]="busy()" (click)="rename()">{{ 'Save the name' | t }}</button>
          }
          <button class="lk" type="button" [disabled]="busy()" (click)="stop()">{{ 'Stop sharing' | t }}</button>
        } @else if (me && state) {
          <button class="btn p" type="button" [disabled]="busy()" (click)="make()">{{ 'Make a link' | t }}</button>
          <button class="lk" type="button" (click)="close()">{{ 'No, thank you' | t }}</button>
        }
        <p class="err" role="status">{{ error() | tx }}</p>
      </div>
    </ui-sheet>
  `,
  styles: `
    :host {
      margin-left: auto;
    }
    .said {
      display: flex;
      align-items: center;
      gap: 8px;
      margin: 16px 0 12px;
      font-weight: 600;
    }
    .field {
      display: grid;
      gap: 6px;
      margin-bottom: 16px;
    }
    .link {
      font-size: 14px;
      text-overflow: ellipsis;
    }
    .hint,
    .field .err {
      margin: 0;
      font-size: 14px;
      line-height: 20px;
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
export class ShareList {
  /** How many things are on the list. An empty list that is not shared has nothing to share. */
  private readonly words = injectWords();

  readonly things = input(0);

  protected readonly sharing = inject(Sharing);
  protected readonly account = inject(Account);
  private readonly messages = inject(Messages);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly document = inject(DOCUMENT);
  private readonly sheet = viewChild.required(Sheet);
  private readonly box = viewChild<ElementRef<HTMLInputElement>>('box');
  private readonly linkBox = viewChild<ElementRef<HTMLInputElement>>('link');
  private readonly opener = viewChild<ElementRef<HTMLButtonElement>>('opener');

  protected readonly opened = signal(false);

  /** The name as typed, starting from the one the list has. */
  protected readonly title = linkedSignal(() => this.sharing.sharing()?.title ?? '');

  /** The list is shared, and the name typed is not the one it has. */
  protected readonly renamed = computed(() => {
    const shared = this.sharing.sharing();
    return !!shared?.shared && oneLine(this.title()) !== shared.title;
  });

  /** What is wrong with the name typed, such as "A name has at most 40 letters." */
  protected readonly wrong = signal('');

  /** Why a press did not work. */
  protected readonly error = signal('');

  protected readonly busy = signal(false);

  /** The phone can hand the link to an app, such as one for messages. */
  protected readonly canSend = typeof navigator !== 'undefined' && 'share' in navigator;

  /** The number of the account, '' for a guest, null until the server has said. */
  private readonly phone = computed(() => {
    const me = this.account.me();
    return me ? (me.phone ?? '') : null;
  });

  constructor() {
    afterRenderEffect(() => {
      if (this.opened()) {
        this.sheet().open();
        // a link that is there is what there is to take: it is chosen, ready to be copied
        pick(untracked(this.linkBox));
      } else {
        this.sheet().close();
      }
    });
    // a guest who went to sign in is back, signed in: the sheet opens again
    effect(() => {
      const phone = this.phone();
      untracked(() => {
        if (!phone || !this.sharing.signingIn) return;
        const soon = Date.now() - this.sharing.signingIn < SOON;
        this.sharing.signingIn = 0;
        if (soon) this.open();
      });
    });
  }

  protected open(): void {
    this.title.set(this.sharing.sharing()?.title ?? '');
    this.wrong.set('');
    this.error.set('');
    this.opened.set(true);
    // it may have been shared or stopped somewhere else meanwhile
    void this.sharing.load().then((answered) => {
      if (!answered && !this.sharing.sharing()) this.error.set(UNSURE);
    });
  }

  protected close(): void {
    // the sheet goes first, so that a message that follows shows on the page, once
    this.sheet().close();
    this.opened.set(false);
  }

  protected typed(text: string): void {
    this.title.set(text);
    this.wrong.set('');
  }

  /** The sign-in page goes back where it came from, and the sheet opens there again. */
  protected signIn(): void {
    this.sharing.signingIn = Date.now();
    this.close();
    void this.router.navigateByUrl('/account');
  }

  protected enter(): void {
    if (!this.sharing.sharing()?.shared) void this.make();
    else if (this.renamed()) void this.rename();
  }

  protected async make(): Promise<void> {
    if (await this.save()) afterNextRender(() => pick(this.linkBox()), { injector: this.injector });
  }

  protected async rename(): Promise<void> {
    if (!(await this.save())) return;
    // the button went away with the change: the focus stays with the name
    this.box()?.nativeElement.focus();
    const title = this.sharing.sharing()?.title;
    this.messages.say(title ? this.words.t('The list is called "{title}" now.', { title }) : this.words.t('The list has no name now.'));
  }

  protected async copy(): Promise<void> {
    try {
      await navigator.clipboard.writeText(this.sharing.link());
      this.messages.say(this.words.t('The link is copied. Paste it in a message to whoever you like.'));
    } catch {
      pick(this.linkBox());
      this.messages.say(this.words.t('Copying did not work here. The link is chosen: please copy it.'));
    }
  }

  protected async send(): Promise<void> {
    const title = this.sharing.sharing()?.title || this.words.t('My wishlist');
    try {
      await navigator.share({ title, url: this.sharing.link() });
    } catch {
      // the shopper changed their mind, or the phone could not: the link is still here to copy
    }
  }

  protected async stop(): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    try {
      await this.sharing.stop();
      this.close();
      // an empty list that is not shared any more has no button to come back to: the focus goes to the heading
      afterNextRender(
        () => {
          if (!this.opener()) this.document.querySelector<HTMLElement>('h1')?.focus();
        },
        { injector: this.injector },
      );
      this.messages.say(this.words.t('Stopped. The link shows nothing any more.'));
    } catch (e) {
      this.error.set(why(e));
    } finally {
      this.busy.set(false);
    }
  }

  /** Shares the list under the name typed, or gives it that name. True when it worked. */
  private async save(): Promise<boolean> {
    if (this.busy()) return false;
    this.busy.set(true);
    this.wrong.set('');
    this.error.set('');
    try {
      await this.sharing.share(this.title());
      return true;
    } catch (e) {
      const about = e instanceof Wrong && e.status === 422 ? e.fields : {};
      if (about['title']) {
        this.wrong.set(about['title']);
        pick(this.box());
      } else {
        this.error.set(why(e));
      }
      return false;
    } finally {
      this.busy.set(false);
    }
  }
}
