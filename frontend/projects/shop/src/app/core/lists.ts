import { isPlatformBrowser } from '@angular/common';
import { DOCUMENT, inject, PLATFORM_ID, Service, signal, type WritableSignal } from '@angular/core';
import { type CartPage, type Lists as Both, Messages, type WishlistPage } from 'ui';

import { API_BASE, Refused } from './api';
import { Pin } from './pin';
import { w } from '../words/t';

const PATIENCE = 10_000;

/** Waits between tries while the shop cannot be reached. The last one repeats. */
const AGAIN = [2_000, 4_000, 8_000, 15_000, 30_000];

export type ListName = 'cart' | 'wishlist';

interface Pages {
  cart: CartPage;
  wishlist: WishlistPage;
}

/** What one list or both, after a move, look like. */
type Taken = Partial<Pages>;

/**
 * A change on its way. "cart" and "wish" are what the person sees from the moment it is made: how many of one thing
 * are in the cart, and whether one thing is saved. The key in the body makes it count once, however often it is sent.
 */
export interface Change {
  readonly method: 'PUT' | 'POST';
  readonly path: string;
  readonly body: { readonly key: string; readonly [field: string]: unknown };
  /** The list the server answers with, or both after a move from one to the other. */
  readonly answers: ListName | 'both';
  readonly cart?: { readonly variant: number; readonly quantity: number };
  /** "id" is the product and the colour: see wishId(). */
  readonly wish?: { readonly id: string; readonly saved: boolean };
  /** A change that sets how a thing is may take the place of the one before it; a move never does. */
  readonly sets: boolean;
}

/** A saved thing is a product in one colour. */
export const wishId = (slug: string, colour: string): string => `${slug}|${colour}`;

/**
 * The cart and the wishlist of this browser, and the changes on their way to the server. A change shows at once and
 * goes in the background, one at a time and in the order they were made, so that a thing moved from the wishlist
 * arrives in the cart before the next press on its "+". While the shop cannot be reached a change is sent again until
 * it arrives. The other tabs of the browser hear of every change. Only the browser asks: on the server side the page
 * is made without the lists.
 */
@Service()
export class Lists {
  private readonly base = inject(API_BASE);
  private readonly pin = inject(Pin);
  private readonly messages = inject(Messages);
  private readonly document = inject(DOCUMENT);
  readonly browser = isPlatformBrowser(inject(PLATFORM_ID));

  /** What the server said last. Null until it was asked. */
  readonly cart = signal<CartPage | null>(null);
  readonly wishlist = signal<WishlistPage | null>(null);

  /** The changes the server has not confirmed yet, oldest first. */
  readonly changes = signal<readonly Change[]>([]);

  private readonly pages: { [L in ListName]: WritableSignal<Pages[L] | null> } = {
    cart: this.cart,
    wishlist: this.wishlist,
  };
  private flying: Change | null = null;
  private tries = 0;
  private timer?: ReturnType<typeof setTimeout>;
  private asked = 0;
  private readonly answered: Record<ListName, number> = { cart: 0, wishlist: 0 };
  /** While true, no change leaves: the browser is signing in or out. */
  private held = false;
  /** Questions up to this one were asked before the browser last signed in or out: about other lists. */
  private since = 0;
  /** Signed in or out: the next answer about the list is taken whatever its version, as versions count per list. */
  private readonly other: Record<ListName, boolean> = { cart: false, wishlist: false };
  /** The lists this page shows: they are asked for again when the person comes back to it. */
  private readonly used = new Set<ListName>();
  private readonly tabs = this.browser && 'BroadcastChannel' in globalThis ? new BroadcastChannel('lists') : null;

  constructor() {
    if (!this.browser) return;
    this.tabs?.addEventListener('message', (e: MessageEvent<Taken>) => this.takeAll(e.data));
    this.document.addEventListener('visibilitychange', () => {
      if (this.document.visibilityState === 'visible') for (const list of this.used) this.load(list);
    });
    const view = this.document.defaultView;
    view?.addEventListener('online', () => this.send(true));
    view?.addEventListener('pageshow', (e) => {
      if (e.persisted) for (const list of this.used) this.load(list);
    });
    // a change made just before the page closes still arrives
    view?.addEventListener('pagehide', () => this.sendAll());
  }

  /** Asks the server how a list is now. */
  async load(list: ListName): Promise<void> {
    if (!this.browser) return;
    this.used.add(list);
    const ticket = ++this.asked;
    try {
      this.take(list, await this.ask<Pages[typeof list]>(this.address(`/api/shop/${list}`, list)), ticket);
    } catch {
      // the list stays as it was; the next change or visit asks again
    }
  }

  /**
   * A change of the cart the person waits for, such as a coupon code: it goes at once, beside the queue, and the cart
   * the server answers with shows here and in the other tabs. A refusal comes as Refused, with words for the person;
   * the cart stays as it was.
   */
  async now(method: 'PUT' | 'DELETE', path: string, body?: unknown): Promise<void> {
    this.used.add('cart');
    const ticket = ++this.asked;
    const answer = await this.ask<CartPage>(this.address(path, 'cart'), {
      method,
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
    if (this.take('cart', answer, ticket)) this.tabs?.postMessage({ cart: answer } satisfies Taken);
  }

  /**
   * Holds the changes back while the browser signs in or out, so that none arrives in the middle: what is made
   * meanwhile goes afterwards, to the lists the browser has then. Waits for the change on its way, a few seconds at most.
   */
  async hold(): Promise<void> {
    this.held = true;
    const until = Date.now() + PATIENCE;
    while (this.flying && Date.now() < until) await new Promise((done) => setTimeout(done, 50));
  }

  /** Lets the changes go again. */
  release(): void {
    this.held = false;
    this.send(true);
  }

  /**
   * The browser signed in or out, so its cart and wishlist are other lists now: both are asked for again, and what the
   * server says next is taken, whatever its version. Then the changes held back go.
   */
  restart(): void {
    if (!this.browser) return;
    this.since = this.asked;
    this.other.cart = this.other.wishlist = true;
    this.load('cart');
    this.load('wishlist');
    this.release();
  }

  /**
   * Adds a change, which shows at once. One that sets a thing takes the place of the last change of that thing while
   * that one has not left yet, so of quick presses only the last is sent.
   */
  add(change: Change): void {
    const all = [...this.changes()];
    let last = all.length - 1;
    while (last >= 0 && !touches(all[last], change)) last--;
    const before = all[last];
    if (change.sets && before?.sets && before !== this.flying && same(before, change)) all[last] = change;
    else all.push(change);
    this.changes.set(all);
    this.send();
  }

  /** Sends the oldest change, then the next, until none is left. */
  private async send(now = false): Promise<void> {
    if (now) {
      clearTimeout(this.timer);
      this.timer = undefined;
    }
    if (this.flying || this.timer || this.held) return;
    const change = this.changes()[0];
    if (!change) return;
    this.flying = change;
    const ticket = ++this.asked;
    try {
      const answer = await this.ask<unknown>(this.address(change.path, change.answers), {
        method: change.method,
        body: JSON.stringify(change.body),
        keepalive: true,
      });
      this.tries = 0;
      this.forget(change);
      const taken = this.takeAnswer(change.answers, answer, ticket);
      if (taken.cart || taken.wishlist) this.tabs?.postMessage(taken);
    } catch (e) {
      if (!(e instanceof Refused)) {
        this.flying = null;
        this.later(change);
        return;
      }
      // the server said no, in words for the person; the lists are asked for again, since the shop knows better
      this.forget(change);
      this.messages.say(e.message);
      for (const list of lists(change.answers)) this.load(list);
    }
    this.flying = null;
    this.send();
  }

  /** The shop could not be reached: the change is kept, and sent again in a while or when the connection is back. */
  private later(change: Change): void {
    if (!this.tries) this.messages.say(SAVED[change.answers]);
    this.timer = setTimeout(
      () => {
        this.timer = undefined;
        this.send();
      },
      AGAIN[Math.min(this.tries, AGAIN.length - 1)],
    );
    this.tries++;
  }

  /** The page closes: every change not sent yet goes now, without waiting for the answers. */
  private sendAll(): void {
    for (const change of this.changes()) {
      if (change === this.flying) continue;
      fetch(this.base + this.address(change.path, change.answers), {
        method: change.method,
        keepalive: true,
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify(change.body),
      }).catch(() => undefined);
    }
  }

  private forget(change: Change): void {
    this.changes.update((all) => all.filter((c) => c !== change));
  }

  private takeAnswer(answers: Change['answers'], answer: unknown, ticket: number): Taken {
    const both = answers === 'both' ? (answer as Both) : ({ [answers]: answer } as Taken);
    const taken: Taken = {};
    if (both.cart && this.take('cart', both.cart, ticket)) taken.cart = both.cart;
    if (both.wishlist && this.take('wishlist', both.wishlist, ticket)) taken.wishlist = both.wishlist;
    return taken;
  }

  /** What another tab was told. */
  private takeAll(taken: Taken): void {
    if (taken.cart) this.take('cart', taken.cart);
    if (taken.wishlist) this.take('wishlist', taken.wishlist);
  }

  /**
   * Takes what the server said, unless something newer is known already: a later version of the list, or of the same
   * version an answer to a later question, for example with a new PIN code. Other tabs send no ticket. An answer to a
   * question asked before the browser signed in or out is about other lists, and is not taken.
   */
  private take<L extends ListName>(list: L, page: Pages[L], ticket = 0): boolean {
    if (ticket && ticket <= this.since) return false;
    const now = this.pages[list]();
    const older =
      !!now && (page.version < now.version || (page.version === now.version && ticket < this.answered[list]));
    if (older && !this.other[list]) return false;
    // only an answer of its own ends it, so that what another tab said meanwhile is not kept for the newest
    if (ticket) this.other[list] = false;
    this.answered[list] = Math.max(this.answered[list], ticket);
    this.pages[list].set(page);
    return true;
  }

  private async ask<T>(path: string, init: RequestInit = {}): Promise<T> {
    const response = await fetch(this.base + path, {
      ...init,
      headers: { accept: 'application/json', ...(init.body ? { 'content-type': 'application/json' } : {}) },
      signal: AbortSignal.timeout(PATIENCE),
    });
    if (response.ok) return response.json();
    // trouble of the shop itself passes; the change is sent again
    if (response.status >= 500 || response.status === 429) throw new Error(`The shop answered ${response.status}.`);
    const problem: { detail?: string } = await response.json().catch(() => ({}));
    throw new Refused(response.status, problem.detail ?? 'That did not work. Please try again.');
  }

  /** Prices and days of the cart are for the PIN code of the person; the wishlist has none of either. */
  private address(path: string, answers: Change['answers']): string {
    const pin = this.pin.code();
    return pin && answers !== 'wishlist' ? `${path}?pin=${pin}` : path;
  }
}

const SAVED: Record<Change['answers'], string> = {
  cart: w('We cannot reach the shop. Your cart is saved as soon as the connection is back.'),
  wishlist: w('We cannot reach the shop. Your wishlist is saved as soon as the connection is back.'),
  both: w('We cannot reach the shop. The move is made as soon as the connection is back.'),
};

function lists(answers: Change['answers']): ListName[] {
  return answers === 'both' ? ['cart', 'wishlist'] : [answers];
}

/** Both changes are about one thing: the same kind in the cart, or the same saved thing. */
function touches(a: Change, b: Change): boolean {
  return (!!a.cart && a.cart.variant === b.cart?.variant) || (!!a.wish && a.wish.id === b.wish?.id);
}

/** Both changes set the same thing in the same way, so the later one says all. */
function same(a: Change, b: Change): boolean {
  return (
    a.method === b.method &&
    a.path === b.path &&
    a.answers === b.answers &&
    a.cart?.variant === b.cart?.variant &&
    a.wish?.id === b.wish?.id
  );
}

/** A random key in the form of a UUID. crypto.randomUUID() is missing on a phone that opens the laptop over http. */
export function newKey(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}
