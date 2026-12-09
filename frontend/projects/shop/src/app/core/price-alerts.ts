import { isPlatformBrowser } from '@angular/common';
import { computed, DOCUMENT, effect, inject, PLATFORM_ID, Service, signal, untracked } from '@angular/core';
import type { PriceAlertChange, PriceAlertOffer, PriceAlertRow, PriceAlertsPage } from 'ui';

import { Account } from './account';
import { API_BASE, Refused } from './api';
import { Wrong } from './orders';
import { digits } from './typed';
import { injectWords } from '../words/t';

const PATIENCE = 10_000;

/** What "Tell me when the price comes down" asks about: one kind of a product, and what it costs now. */
export interface PriceAsking {
  readonly variant: number;
  /** As people say it, such as "Everyday shoes, Green, size 6". */
  readonly name: string;
  /** What it costs now, without delivery, such as "649.00". */
  readonly price: string;
}

/**
 * A price to start from: about a tenth less than the price now, in whole tens from ₹100 up, such as 580 for "649.00".
 * Empty when there is no lower price in whole rupees.
 */
export function suggested(price: string): string {
  const now = Number(price);
  const tenth = Math.floor(Math.ceil(now) * 0.9);
  const round = tenth >= 100 ? tenth - (tenth % 10) : tenth;
  return round >= 1 && round < now ? String(round) : '';
}

/**
 * A price in whole rupees as it was typed, with commas, spaces, "₹" or ".00", and in the digits of any script, as plain
 * digits: "1,499" and "१४९९" are "1499". Empty when it is not one, such as for "499.50" or "0".
 */
export function wholeRupees(typed: string): string {
  const bare = typed.replace(/[\s,₹]/g, '').replace(/\.0{1,2}$/, '');
  if (!/^\p{Nd}{1,7}$/u.test(bare)) return '';
  const price = Number(digits(bare));
  return price >= 1 ? String(price) : '';
}

/**
 * "Tell me when the price comes down": one text, once, to the phone of the account, when a thing costs what the shopper
 * said or less, without delivery, and can be bought; one email with it when the account has an email address. Only
 * someone who signed in has them, as the text goes to the number of the account. Only the browser asks.
 */
@Service()
export class PriceAlerts {
  private readonly words = injectWords();

  private readonly base = inject(API_BASE);
  private readonly account = inject(Account);
  private readonly document = inject(DOCUMENT);
  private readonly browser = isPlatformBrowser(inject(PLATFORM_ID));
  private readonly tabs =
    this.browser && 'BroadcastChannel' in globalThis ? new BroadcastChannel('price-alerts') : null;

  /** What the server said last for this account. Null until it was asked, and for a guest. */
  readonly page = signal<PriceAlertsPage | null>(null);

  /** The price alerts that wait, newest first. */
  readonly rows = computed(() => this.page()?.rows ?? []);

  private readonly byKind = computed(() => new Map(this.rows().map((row) => [row.variant, row])));

  /** The thing the sheet asks about. Null while it is closed. */
  readonly asking = signal<PriceAsking | null>(null);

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
    // a price alert asked for or stopped in another tab, or a text that went out meanwhile
    this.tabs?.addEventListener('message', () => this.load());
    this.document.addEventListener('visibilitychange', () => {
      if (this.document.visibilityState === 'visible') this.load();
    });
  }

  /** The price alert that waits for this kind, as far as is known. */
  waiting(variant: number): PriceAlertRow | undefined {
    return this.byKind().get(variant);
  }

  /** "Tell me when the price comes down": opens the sheet, where a guest is asked to sign in first. */
  open(thing: PriceAsking): void {
    this.asking.set(thing);
  }

  /** The words the shopper agrees to for a price in whole rupees, such as "499", from the server. */
  offer(variant: number, atMost: string): Promise<PriceAlertOffer> {
    return this.ask<PriceAlertOffer>('GET', `/api/shop/price-alerts/${variant}?atMost=${encodeURIComponent(atMost)}`);
  }

  /** The shopper agreed to the words of the offer; the server keeps them with the price alert. */
  want(offer: PriceAlertOffer): Promise<void> {
    return this.change(offer.variant, { wanted: true, atMost: Number(offer.atMost), words: offer.words });
  }

  /** No text for this thing. Stopping one that does not wait is fine. */
  stop(variant: number): Promise<void> {
    return this.change(variant, { wanted: false });
  }

  /** Asks the server which price alerts wait. */
  async load(): Promise<void> {
    const phone = this.phone();
    if (!this.browser || !phone) return;
    const turn = ++this.turn;
    try {
      const page = await this.ask<PriceAlertsPage>('GET', '/api/shop/price-alerts');
      if (turn === this.turn && phone === this.phone()) this.page.set(page);
    } catch {
      // it stays as it was; the next visit asks again
    }
  }

  private async change(variant: number, change: PriceAlertChange): Promise<void> {
    const phone = this.phone();
    const page = await this.ask<PriceAlertsPage>('PUT', `/api/shop/price-alerts/${variant}`, change);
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
    const problem: { detail?: string; fields?: Record<string, string> } = await response.json().catch(() => ({}));
    throw new Wrong(response.status, problem.detail ? this.words.tx(problem.detail) : this.words.t('That did not work. Please try again.'), this.words.txEach(problem.fields ?? {}));
  }
}
