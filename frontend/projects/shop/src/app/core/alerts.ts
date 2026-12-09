import { isPlatformBrowser } from '@angular/common';
import { computed, DOCUMENT, effect, inject, PLATFORM_ID, Service, signal, untracked } from '@angular/core';
import type { AlertChange, AlertOffer, AlertsPage } from 'ui';

import { Account } from './account';
import { API_BASE, Refused } from './api';
import { injectWords, w } from '../words/t';

const PATIENCE = 10_000;

/** What "Tell me when it is back" asks about: one kind of a product. */
export interface Asking {
  readonly variant: number;
  /** As people say it, such as "Everyday shoes, Green, size 6". */
  readonly name: string;
}

/** One kind of a product as people say it, such as "Everyday shoes, Green, size 6". */
export function named(product: string, colour: string, size: string): string {
  return [product, colour, size && `size ${size}`].filter(Boolean).join(', ');
}

/** What went wrong, as a sentence for people. */
export function why(e: unknown): string {
  return e instanceof Refused ? e.message : w('That did not work. Please try again.');
}

/** What is said once an alert is stopped, to an account with an email address or without. */
export function stopped(email?: string): string {
  return email ? w('Stopped. No text or email will come for it.') : w('Stopped. No text will come for it.');
}

/**
 * "Tell me when it is back": one text, once, to the phone of the account, when a thing that is sold out can be bought
 * again, and one email with it when the account has an email address. Only someone who signed in has alerts, as the
 * text goes to the number of the account; a guest signs in first and then sees the words to agree to. Only the browser
 * asks: a page made on the server shows no alerts.
 */
@Service()
export class Alerts {
  private readonly words = injectWords();

  private readonly base = inject(API_BASE);
  private readonly account = inject(Account);
  private readonly document = inject(DOCUMENT);
  private readonly browser = isPlatformBrowser(inject(PLATFORM_ID));
  private readonly tabs = this.browser && 'BroadcastChannel' in globalThis ? new BroadcastChannel('alerts') : null;

  /** What the server said last for this account. Null until it was asked, and for a guest. */
  readonly page = signal<AlertsPage | null>(null);

  /** The alerts that wait, newest first. */
  readonly rows = computed(() => this.page()?.rows ?? []);

  private readonly waiting = computed(() => new Set(this.rows().map((row) => row.variant)));

  /** The thing the sheet asks about. Null while it is closed. */
  readonly asking = signal<Asking | null>(null);

  /** The number of the account, '' for a guest, null until the server has said. */
  private readonly phone = computed(() => {
    const me = this.account.me();
    return me ? (me.phone ?? '') : null;
  });

  /** Counts the questions to the server, so that an answer that was overtaken changes nothing. */
  private turn = 0;

  constructor() {
    if (!this.browser) return;
    // signed in or out, here or in another tab
    effect(() => {
      const phone = this.phone();
      untracked(() => {
        if (phone === null) return;
        this.turn++;
        this.page.set(null);
        if (phone) this.load();
      });
    });
    // an alert asked for or stopped in another tab, or a text that went out meanwhile
    this.tabs?.addEventListener('message', () => this.load());
    this.document.addEventListener('visibilitychange', () => {
      if (this.document.visibilityState === 'visible') this.load();
    });
  }

  /** Whether an alert waits for this kind, as far as is known. */
  waits(variant: number): boolean {
    return this.waiting().has(variant);
  }

  /** "Tell me when it is back": opens the sheet with the words to agree to, or asks a guest to sign in first. */
  open(thing: Asking): void {
    this.asking.set(thing);
  }

  /** The words the shopper agrees to, from the server, and whether the alert waits already. */
  offer(variant: number): Promise<AlertOffer> {
    return this.ask<AlertOffer>('GET', `/api/shop/alerts/${variant}`);
  }

  /** The shopper agreed to the words; the server keeps them with the alert. */
  want(variant: number, words: string): Promise<void> {
    return this.change(variant, { wanted: true, words });
  }

  /** No text for this thing. Stopping one that does not wait is fine. */
  stop(variant: number): Promise<void> {
    return this.change(variant, { wanted: false });
  }

  /** Asks the server which alerts wait. */
  async load(): Promise<void> {
    const phone = this.phone();
    if (!this.browser || !phone) return;
    const turn = ++this.turn;
    try {
      const page = await this.ask<AlertsPage>('GET', '/api/shop/alerts');
      if (turn === this.turn && phone === this.phone()) this.page.set(page);
    } catch {
      // it stays as it was; the next visit asks again
    }
  }

  private async change(variant: number, change: AlertChange): Promise<void> {
    const phone = this.phone();
    const page = await this.ask<AlertsPage>('PUT', `/api/shop/alerts/${variant}`, change);
    if (phone !== this.phone()) return;
    // a list asked for before this answer came is older than it
    this.turn++;
    this.page.set(page);
    this.tabs?.postMessage('changed');
  }

  private async ask<T>(method: 'GET' | 'PUT', path: string, body?: unknown): Promise<T> {
    let response: Response;
    try {
      response = await fetch(this.base + path, {
        method,
        headers: { accept: 'application/json', ...(body === undefined ? {} : { 'content-type': 'application/json' }) },
        body: body === undefined ? undefined : JSON.stringify(body),
        cache: 'no-store',
        signal: AbortSignal.timeout(PATIENCE),
      });
    } catch {
      throw new Refused(0, this.words.t('We cannot reach the shop. Check your connection and try again.'));
    }
    if (response.ok) return response.json();
    const problem: { detail?: string } = await response.json().catch(() => ({}));
    throw new Refused(response.status, problem.detail ? this.words.tx(problem.detail) : this.words.t('That did not work. Please try again.'));
  }
}
