import { isPlatformBrowser } from '@angular/common';
import {
  computed,
  DOCUMENT,
  inject,
  makeStateKey,
  PLATFORM_ID,
  REQUEST,
  Service,
  signal,
  TransferState,
} from '@angular/core';
import type {
  AccountEmail,
  CodeSent,
  Deleting,
  EmailCodeSent,
  Gone,
  Shopper,
  TestInbox,
  TestMailbox,
  Welcome,
} from 'ui';

import { API_BASE, Refused } from './api';
import { Lists } from './lists';
import { injectWords } from '../words/t';

const PATIENCE = 10_000;

/** Whether the browser had the cookie of someone signed in when the page was made on the server. */
const GUESS = makeStateKey<boolean>('signed-in');

/**
 * Who is shopping: someone who signed in with a code sent to their phone, or a guest. Signing in keeps what the guest
 * had in the cart and wishlist; signing out leaves the browser as a new guest, with nothing. The other tabs of the
 * browser hear of it. Only the browser asks who it is: a page made on the server knows no phone number. Someone signed in
 * may add an email address, confirmed with a code emailed to it; what the shop texts them then goes there too.
 */
@Service()
export class Account {
  private readonly words = injectWords();

  private readonly base = inject(API_BASE);
  private readonly lists = inject(Lists);
  private readonly document = inject(DOCUMENT);
  private readonly browser = isPlatformBrowser(inject(PLATFORM_ID));
  private readonly tabs = this.browser && 'BroadcastChannel' in globalThis ? new BroadcastChannel('account') : null;

  /** What the server said last. Null until it was asked. */
  readonly me = signal<Shopper | null>(null);

  /**
   * Until the server has said, the cookie tells: the server reads it when it makes the page, and the browser takes
   * that over, so the first page is the same in both. Script cannot read the cookie itself.
   */
  private readonly guess: boolean;

  /** Signed in, as far as is known. */
  readonly signedIn = computed(() => {
    const me = this.me();
    return me ? !!me.phone : this.guess;
  });

  constructor() {
    const carried = inject(TransferState);
    if (!this.browser) {
      const cookies = inject(REQUEST, { optional: true })?.headers.get('cookie') ?? '';
      this.guess = /(?:^|;\s*)(?:__Host-)?shopper=[^;\s]/.test(cookies);
      carried.set(GUESS, this.guess);
      return;
    }
    this.guess = carried.get(GUESS, false);
    this.load();
    // signed in or out in another tab, or out everywhere on another device
    this.tabs?.addEventListener('message', () => this.load());
    this.document.addEventListener('visibilitychange', () => {
      if (this.document.visibilityState === 'visible') this.load();
    });
  }

  /** Asks the server who is shopping. */
  async load(): Promise<void> {
    if (!this.browser) return;
    try {
      this.know(await this.ask<Shopper>('/api/shop/me'));
    } catch {
      // it stays as it was; the next visit asks again
    }
  }

  /** Texts a code to a phone. Another can be asked for after "again" seconds. */
  code(phone: string): Promise<CodeSent> {
    return this.ask('/api/shop/sign-in/code', { phone });
  }

  /**
   * Signs in with the code. The changes of the cart and the wishlist wait meanwhile, so that none arrives in the
   * middle; afterwards they go to the account, which has what the guest had too.
   */
  async signIn(phone: string, code: string): Promise<Welcome> {
    await this.lists.hold();
    let welcome: Welcome;
    try {
      welcome = await this.ask<Welcome>('/api/shop/sign-in', { phone, code });
    } catch (e) {
      this.lists.release();
      throw e;
    }
    this.me.set({ notice: '', emailNotice: '', testInbox: false, ...this.me(), phone: welcome.phone, email: undefined });
    this.lists.restart();
    this.tabs?.postMessage('in');
    // the account may have an email address already
    void this.load();
    return welcome;
  }

  /** Signs this browser out, or with "everywhere" every browser of the account. The browser is a new guest after it. */
  async signOut(everywhere = false): Promise<void> {
    await this.lists.hold();
    try {
      this.me.set(await this.ask<Shopper>('/api/shop/sign-out', { everywhere }));
    } catch (e) {
      this.lists.release();
      throw e;
    }
    this.lists.restart();
    this.tabs?.postMessage('out');
  }

  /** The texts of the last day to a number, newest first, where they are shown instead of sent: see testInbox. */
  inbox(phone: string): Promise<TestInbox> {
    return this.ask(`/api/shop/test-inbox?${new URLSearchParams({ phone })}`);
  }

  /** Emails a code to an address, to add it to the account. Another can be asked for after "again" seconds. */
  emailCode(email: string): Promise<EmailCodeSent> {
    return this.ask('/api/shop/email/code', { email });
  }

  /** Keeps the address with the account when the code is right, in place of one it had. */
  async keepEmail(email: string, code: string): Promise<void> {
    this.emailIs(await this.ask<AccountEmail>('/api/shop/email', { email, code }));
  }

  /** Takes the address off the account: nothing more is emailed to it. */
  async removeEmail(email: string): Promise<void> {
    this.emailIs(await this.ask<AccountEmail>('/api/shop/email/remove', { email }));
  }

  /** The emails of the last day to an address, newest first, where they are shown instead of sent: see testInbox. */
  mailbox(email: string): Promise<TestMailbox> {
    return this.ask(`/api/shop/test-mailbox?${new URLSearchParams({ email })}`);
  }

  /** A copy of what the shop keeps about the shopper, as a file to save, with the name to save it as. */
  async yourData(): Promise<{ name: string; file: Blob }> {
    const response = await this.send('/api/shop/account/data');
    const name = /filename="([^"]+)"/.exec(response.headers.get('content-disposition') ?? '')?.[1];
    return { name: name ?? 'your-data.json', file: await response.blob() };
  }

  /** What deleting the account does now: what is still under way, if something is, and what the shop keeps anyway. */
  deleting(): Promise<Deleting> {
    return this.ask('/api/shop/account/delete');
  }

  /** Texts the code that deletes the account. Another can be asked for after "again" seconds. */
  deleteCode(): Promise<CodeSent> {
    return this.ask('/api/shop/account/delete/code', {});
  }

  /**
   * Deletes the account when the code is right. This browser is a new guest after it, with nothing, and so is every
   * other browser of the account; the other tabs hear of it.
   */
  async delete(code: string): Promise<Gone> {
    await this.lists.hold();
    let gone: Gone;
    try {
      gone = await this.ask<Gone>('/api/shop/account/delete', { code });
    } catch (e) {
      this.lists.release();
      throw e;
    }
    this.me.set({ notice: '', emailNotice: '', testInbox: false, ...this.me(), phone: undefined, email: undefined });
    this.lists.restart();
    this.tabs?.postMessage('out');
    void this.load();
    return gone;
  }

  private emailIs(now: AccountEmail): void {
    const me = this.me();
    if (me) this.me.set({ ...me, email: now.email });
    this.tabs?.postMessage('email');
  }

  private know(me: Shopper): void {
    const before = this.me();
    this.me.set(me);
    if (before && (before.phone ?? null) !== (me.phone ?? null)) this.lists.restart();
  }

  private async ask<T>(path: string, body?: unknown): Promise<T> {
    return (await this.send(path, body)).json();
  }

  /** Sends to the server; an answer that is no yes comes back as a Refused, in words for the shopper. */
  private async send(path: string, body?: unknown): Promise<Response> {
    let response: Response;
    try {
      response = await fetch(this.base + path, {
        method: body === undefined ? 'GET' : 'POST',
        headers: { accept: 'application/json', ...(body === undefined ? {} : { 'content-type': 'application/json' }) },
        body: body === undefined ? undefined : JSON.stringify(body),
        cache: 'no-store',
        signal: AbortSignal.timeout(PATIENCE),
      });
    } catch {
      throw new Refused(0, this.words.t('We cannot reach the shop. Check your connection and try again.'));
    }
    if (response.ok) return response;
    const problem: { detail?: string } = await response.json().catch(() => ({}));
    throw new Refused(response.status, problem.detail ? this.words.tx(problem.detail) : this.words.t('That did not work. Please try again.'));
  }
}
