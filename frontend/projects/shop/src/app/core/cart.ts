import { isPlatformBrowser } from '@angular/common';
import { computed, DOCUMENT, effect, inject, PLATFORM_ID, Service, signal, untracked } from '@angular/core';
import { type Card, type CartLine, type CartPage, Messages } from 'ui';

import { API_BASE, Refused } from './api';
import { Pin } from './pin';

const PATIENCE = 10_000;

/** Waits between tries while the shop cannot be reached. The last one repeats. */
const AGAIN = [2_000, 4_000, 8_000, 15_000, 30_000];

/** A change on its way: how many of one thing, and the key that makes it count once however often it is sent. */
interface Wish {
  quantity: number;
  key: string;
}

/**
 * The cart of this browser. A change shows at once and goes to the server in the background, one at a time; while the
 * shop cannot be reached it is sent again until it arrives. The other tabs of the browser hear of every change.
 * Only the browser asks for the cart: on the server side the page is made without it.
 */
@Service()
export class Cart {
  private readonly base = inject(API_BASE);
  private readonly pin = inject(Pin);
  private readonly messages = inject(Messages);
  private readonly document = inject(DOCUMENT);
  private readonly browser = isPlatformBrowser(inject(PLATFORM_ID));

  /** What the server said last. Null until it was asked. */
  readonly page = signal<CartPage | null>(null);

  /** The changes the server has not confirmed yet: the newest one for each thing. */
  private readonly wishes = signal<ReadonlyMap<number, Wish>>(new Map());

  /** The drawer with the cart is open. */
  readonly open = signal(false);

  /** A product of the wall whose size is being chosen before it goes in. */
  readonly choosing = signal<Card | null>(null);

  /** How many things are in the cart, changes on their way included. */
  readonly count = computed(() => {
    const page = this.page();
    let count = page?.count ?? 0;
    for (const [variant, wish] of this.wishes()) count += wish.quantity - (find(page, variant)?.quantity ?? 0);
    return Math.max(count, 0);
  });

  /** The lines with the numbers the person chose. A new thing shows once the server has its name and photo. */
  readonly lines = computed<CartLine[]>(() => {
    const wishes = this.wishes();
    return (this.page()?.lines ?? []).flatMap((line) => {
      const quantity = wishes.get(line.variant)?.quantity ?? line.quantity;
      return quantity ? [{ ...line, quantity }] : [];
    });
  });

  /** A change is on its way, so the amounts of the page are about to change. */
  readonly saving = computed(() => this.wishes().size > 0);

  private flying: { variant: number; key: string } | null = null;
  private tries = 0;
  private timer?: ReturnType<typeof setTimeout>;
  private asked = 0;
  private answered = 0;
  private readonly tabs = this.browser && 'BroadcastChannel' in globalThis ? new BroadcastChannel('cart') : null;

  constructor() {
    if (!this.browser) return;
    // prices and days come for the PIN code of the person, so a new PIN code asks again
    effect(() => {
      this.pin.code();
      untracked(() => this.load());
    });
    this.tabs?.addEventListener('message', (e: MessageEvent<CartPage>) => this.take(e.data));
    this.document.addEventListener('visibilitychange', () => this.document.visibilityState === 'visible' && this.load());
    const view = this.document.defaultView;
    view?.addEventListener('online', () => this.send(true));
    view?.addEventListener('pageshow', (e) => e.persisted && this.load());
    // a change made just before the page closes still arrives
    view?.addEventListener('pagehide', () => this.sendAll());
  }

  /** How many of one thing are in the cart, as far as the person can tell. */
  quantity(variant: number): number {
    return this.wishes().get(variant)?.quantity ?? find(this.page(), variant)?.quantity ?? 0;
  }

  /** Sets how many of one thing are in the cart; 0 takes it out. */
  set(variant: number, quantity: number): void {
    const wishes = new Map(this.wishes());
    wishes.set(variant, { quantity, key: newKey() });
    this.wishes.set(wishes);
    this.send();
  }

  /** Puts one in, and says so with a way to the cart. */
  add(variant: number): void {
    this.set(variant, this.quantity(variant) + 1);
    this.messages.say('Added to your cart.', { label: 'View cart', run: () => this.open.set(true) });
  }

  /** Takes a thing out, and says so with a way to put it back as it was. */
  remove(variant: number, name: string): void {
    const had = this.quantity(variant);
    this.set(variant, 0);
    this.messages.say(`${name} was taken out.`, { label: 'Undo', run: () => this.set(variant, had) });
  }

  /** Asks the server what is in the cart now. */
  async load(): Promise<void> {
    if (!this.browser) return;
    const ticket = ++this.asked;
    try {
      this.take(await this.ask(this.path()), ticket);
    } catch {
      // the cart stays as it was; the next change or visit asks again
    }
  }

  /** Sends the oldest change, then the next, until none is left. */
  private async send(now = false): Promise<void> {
    if (now) {
      clearTimeout(this.timer);
      this.timer = undefined;
    }
    if (this.flying || this.timer) return;
    const first = this.wishes().entries().next();
    if (first.done) return;
    const [variant, wish] = first.value;
    this.flying = { variant, key: wish.key };
    const ticket = ++this.asked;
    try {
      const page = await this.ask(this.path(variant), { method: 'PUT', body: JSON.stringify(wish), keepalive: true });
      this.tries = 0;
      this.forget(variant, wish.key);
      if (this.take(page, ticket)) this.tabs?.postMessage(page);
    } catch (e) {
      if (!(e instanceof Refused)) {
        this.flying = null;
        this.later();
        return;
      }
      // the server said no, in words for the person; the cart is asked for again, since the shop knows better
      this.forget(variant, wish.key);
      this.messages.say(e.message);
      this.load();
    }
    this.flying = null;
    this.send();
  }

  /** The shop could not be reached: the change is kept, and sent again in a while or when the connection is back. */
  private later(): void {
    if (!this.tries) this.messages.say('We cannot reach the shop. Your cart is saved as soon as the connection is back.');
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
    for (const [variant, wish] of this.wishes()) {
      if (this.flying?.key === wish.key) continue;
      fetch(this.base + this.path(variant), {
        method: 'PUT',
        keepalive: true,
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify(wish),
      }).catch(() => undefined);
    }
  }

  /** The change has arrived, unless the person changed the same thing again meanwhile. */
  private forget(variant: number, key: string): void {
    if (this.wishes().get(variant)?.key !== key) return;
    const wishes = new Map(this.wishes());
    wishes.delete(variant);
    this.wishes.set(wishes);
  }

  /**
   * Takes what the server said, unless something newer is known already: a later version of the cart, or of the same
   * version an answer to a later question, for example with a new PIN code. Other tabs send no ticket.
   */
  private take(page: CartPage, ticket = 0): boolean {
    const now = this.page();
    if (now && (page.version < now.version || (page.version === now.version && ticket < this.answered))) return false;
    this.answered = Math.max(this.answered, ticket);
    this.page.set(page);
    return true;
  }

  private async ask(path: string, init: RequestInit = {}): Promise<CartPage> {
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

  private path(variant?: number): string {
    const pin = this.pin.code();
    return `/api/shop/cart${variant === undefined ? '' : `/${variant}`}${pin ? `?pin=${pin}` : ''}`;
  }
}

function find(page: CartPage | null, variant: number): CartLine | undefined {
  return page?.lines.find((line) => line.variant === variant);
}

/** A random key in the form of a UUID. crypto.randomUUID() is missing on a phone that opens the laptop over http. */
function newKey(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}
