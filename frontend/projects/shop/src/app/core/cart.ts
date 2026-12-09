import { computed, effect, inject, Service, signal, untracked } from '@angular/core';
import { type CartLine, type CartPage, Messages, type WishRow } from 'ui';

import { Refused } from './api';
import { Lists, newKey } from './lists';
import { Pin } from './pin';
import { injectWords } from '../words/t';

/** A thing whose size is being chosen: after "+" on the wall, or after "Choose size" in the wishlist. */
export interface Choosing {
  readonly slug: string;
  readonly name: string;
  readonly colour: string;
  /** The size moves this saved thing out of the wishlist and into the cart. Without it, the size goes in. */
  readonly moving?: WishRow;
}

/**
 * The cart of this browser. A change shows at once and goes to the server in the background: see Lists. Only the
 * browser asks for the cart: on the server side the page is made without it.
 */
@Service()
export class Cart {
  private readonly words = injectWords();

  private readonly lists = inject(Lists);
  private readonly pin = inject(Pin);
  private readonly messages = inject(Messages);

  /** What the server said last. Null until it was asked. */
  readonly page = this.lists.cart.asReadonly();

  /** The drawer with the cart is open. */
  readonly open = signal(false);

  /** A product whose size is being chosen before it goes in. */
  readonly choosing = signal<Choosing | null>(null);

  /** Of the changes the server has not confirmed yet, the newest number of each thing. */
  private readonly wishes = computed(() => {
    const wishes = new Map<number, number>();
    for (const change of this.lists.changes()) if (change.cart) wishes.set(change.cart.variant, change.cart.quantity);
    return wishes;
  });

  /** How many things are in the cart, changes on their way included. */
  readonly count = computed(() => {
    const page = this.page();
    let count = page?.count ?? 0;
    for (const [variant, quantity] of this.wishes()) count += quantity - (find(page, variant)?.quantity ?? 0);
    return Math.max(count, 0);
  });

  /** The lines with the numbers the person chose. A new thing shows once the server has its name and photo. */
  readonly lines = computed<CartLine[]>(() => {
    const wishes = this.wishes();
    return (this.page()?.lines ?? []).flatMap((line) => {
      const quantity = wishes.get(line.variant) ?? line.quantity;
      return quantity ? [{ ...line, quantity }] : [];
    });
  });

  /** A change is on its way, so the amounts of the page are about to change. */
  readonly saving = computed(() => this.wishes().size > 0);

  constructor() {
    if (!this.lists.browser) return;
    // prices and days come for the PIN code of the person, so a new PIN code asks again
    effect(() => {
      this.pin.code();
      untracked(() => this.lists.load('cart'));
    });
  }

  /** How many of one thing are in the cart, as far as the person can tell. */
  quantity(variant: number): number {
    return this.wishes().get(variant) ?? find(this.page(), variant)?.quantity ?? 0;
  }

  /** Sets how many of one thing are in the cart; 0 takes it out. */
  set(variant: number, quantity: number): void {
    this.lists.add({
      method: 'PUT',
      path: `/api/shop/cart/${variant}`,
      body: { quantity, key: newKey() },
      answers: 'cart',
      cart: { variant, quantity },
      sets: true,
    });
  }

  /** Puts one in, and says so with a way to the cart. */
  add(variant: number): void {
    this.set(variant, this.quantity(variant) + 1);
    this.messages.say(this.words.t('Added to your cart.'), { label: this.words.t('View cart'), run: () => this.open.set(true) });
  }

  /** Takes a thing out, and says so with a way to put it back as it was. */
  remove(variant: number, name: string): void {
    const had = this.quantity(variant);
    this.set(variant, 0);
    this.messages.say(this.words.t('{name} was taken out.', { name }), { label: this.words.t('Undo'), run: () => this.set(variant, had) });
  }

  /**
   * Puts a coupon into the cart, in the place of the one it had. Says nothing itself: the answer is '' when it went in,
   * or the words that say why not, for the person, next to the box where they typed it.
   */
  coupon(code: string): Promise<string> {
    return this.couponChange('PUT', { code });
  }

  /** Takes the coupon out of the cart. The answer is '' when it is out, or the words that say why not. */
  dropCoupon(): Promise<string> {
    return this.couponChange('DELETE');
  }

  private async couponChange(method: 'PUT' | 'DELETE', body?: { code: string }): Promise<string> {
    try {
      await this.lists.now(method, '/api/shop/cart/coupon', body);
      return '';
    } catch (e) {
      return e instanceof Refused ? e.message : this.words.t('We cannot reach the shop. Please try again.');
    }
  }

  /** Asks the server what is in the cart now. */
  load(): Promise<void> {
    return this.lists.load('cart');
  }
}

/** How many of a line that left the cart can go back in: all of them, or as many as are left. */
export function canHave(line: CartLine): number {
  return line.stand === 'FEW' && line.left ? line.left : line.quantity;
}

function find(page: CartPage | null, variant: number): CartLine | undefined {
  return page?.lines.find((line) => line.variant === variant);
}
