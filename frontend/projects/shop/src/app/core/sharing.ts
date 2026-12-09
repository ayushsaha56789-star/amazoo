import { isPlatformBrowser } from '@angular/common';
import { computed, DOCUMENT, effect, inject, PLATFORM_ID, Service, signal, untracked } from '@angular/core';
import type { ListSharing, ListSharingChange } from 'ui';

import { Account } from './account';
import { API_BASE, Refused } from './api';
import { Wrong } from './orders';
import { injectWords } from '../words/t';

const PATIENCE = 10_000;

/** Where the server has the list that a link shows, to anybody. */
export const sharedList = (token: string) => `/api/shop/lists/${encodeURIComponent(token)}`;

/**
 * Sharing the wishlist. Its owner, signed in, makes a link and may give the list a name; whoever has the link sees the
 * things on the list at today's prices, never who made it. Stopping ends the link for good, and sharing again makes a
 * new one. Only the browser asks whether the list is shared.
 */
@Service()
export class Sharing {
  private readonly words = injectWords();

  private readonly base = inject(API_BASE);
  private readonly account = inject(Account);
  private readonly document = inject(DOCUMENT);
  private readonly browser = isPlatformBrowser(inject(PLATFORM_ID));
  private readonly tabs =
    this.browser && 'BroadcastChannel' in globalThis ? new BroadcastChannel('wishlist-share') : null;

  /** Whether the wishlist of the account is shared, as the server said last. Null until asked, and for a guest. */
  readonly sharing = signal<ListSharing | null>(null);

  /** The link that shows the list, such as "https://shop.example/list/…". Empty while it is not shared. */
  readonly link = computed(() => {
    const token = this.sharing()?.token;
    return token ? `${this.document.location.origin}/list/${token}` : '';
  });

  /** When a guest went to sign in to share their list: the sheet opens again when they come back soon. */
  signingIn = 0;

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
        this.sharing.set(null);
        if (phone) void this.load();
      });
    });
    // shared, named or stopped in another tab
    this.tabs?.addEventListener('message', () => void this.load());
  }

  /** Shares the list under a name, which may be empty, or gives the shared list a new name: its link stays the same. */
  share(title: string): Promise<void> {
    return this.change({ shared: true, title });
  }

  /** Stops sharing: the link shows nothing any more, also once the list is shared again. */
  stop(): Promise<void> {
    return this.change({ shared: false });
  }

  /** Asks the server whether the list is shared. False when it could not say. */
  async load(): Promise<boolean> {
    const phone = this.phone();
    if (!this.browser || !phone) return true;
    const turn = ++this.turn;
    try {
      const sharing = await this.ask<ListSharing>('GET');
      if (turn === this.turn && phone === this.phone()) this.sharing.set(sharing);
      return true;
    } catch {
      // it stays as it was; the sheet asks again when it opens
      return false;
    }
  }

  private async change(change: ListSharingChange): Promise<void> {
    const phone = this.phone();
    const sharing = await this.ask<ListSharing>('PUT', change);
    if (phone !== this.phone()) return;
    // an answer asked for before this one came is older than it
    this.turn++;
    this.sharing.set(sharing);
    this.tabs?.postMessage('changed');
  }

  private async ask<T>(method: 'GET' | 'PUT', body?: unknown): Promise<T> {
    let response: Response;
    try {
      response = await fetch(this.base + '/api/shop/wishlist-share', {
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
