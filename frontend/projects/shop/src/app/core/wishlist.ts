import { computed, inject, linkedSignal, Service } from '@angular/core';
import { Router } from '@angular/router';
import { Messages, type WishRow } from 'ui';

import { Cart } from './cart';
import { Lists, newKey, wishId } from './lists';

/** What a heart saves: a product in one colour, with its size when one is chosen. */
export interface Saving {
  readonly slug: string;
  readonly name: string;
  readonly colour: string;
  readonly size?: string;
}

export const rowId = (row: { slug: string; colour: string }): string => wishId(row.slug, row.colour);

/**
 * The wishlist of this browser: things saved with the heart, to buy later or to keep an eye on. A change shows at once
 * and goes to the server in the background, in turn with the changes of the cart: see Lists.
 */
@Service()
export class Wishlist {
  private readonly lists = inject(Lists);
  private readonly cart = inject(Cart);
  private readonly messages = inject(Messages);
  private readonly router = inject(Router);

  /** What the server said last. Null until it was asked. */
  readonly page = this.lists.wishlist.asReadonly();

  /** Of the changes the server has not confirmed yet, the newest of each thing: saved or not. */
  private readonly wishes = computed(() => {
    const wishes = new Map<string, boolean>();
    for (const change of this.lists.changes()) if (change.wish) wishes.set(change.wish.id, change.wish.saved);
    return wishes;
  });

  /** Every row the server has shown, so that a thing that comes back with Undo is there at once, in its place. */
  private readonly seen = linkedSignal<WishRow[] | undefined, ReadonlyMap<string, WishRow>>({
    source: () => this.page()?.rows,
    computation: (rows, before) => {
      const seen = new Map(before?.value);
      for (const row of rows ?? []) seen.set(rowId(row), row);
      return seen;
    },
  });

  /** The saved things, newest first. A thing saved just now shows once the server has its name and photo. */
  readonly rows = computed<WishRow[]>(() => {
    // read every time, so that no page of the server goes by without its rows being kept
    const seen = this.seen();
    const wishes = this.wishes();
    const rows = (this.page()?.rows ?? []).filter((row) => wishes.get(rowId(row)) ?? true);
    const shown = new Set(rows.map(rowId));
    for (const [id, saved] of wishes) {
      const row = seen.get(id);
      if (saved && row && !shown.has(id)) rows.push(row);
    }
    return rows.sort((a, b) => Date.parse(b.saved) - Date.parse(a.saved));
  });

  /** How many things are saved, changes on their way included. */
  readonly count = computed(() => {
    const page = this.page();
    const there = new Set(page?.rows.map(rowId));
    let count = page?.count ?? 0;
    for (const [id, saved] of this.wishes()) count += Number(saved) - Number(there.has(id));
    return Math.max(count, 0);
  });

  constructor() {
    this.lists.load('wishlist');
  }

  /** Whether a product in one colour is saved, as far as the person can tell. */
  saved(slug: string, colour: string): boolean {
    const id = wishId(slug, colour);
    return this.wishes().get(id) ?? this.page()?.rows.some((row) => rowId(row) === id) ?? false;
  }

  /** The heart: saves a thing, or takes it out again, and says so. The page stays where it is. */
  toggle(thing: Saving): void {
    if (this.saved(thing.slug, thing.colour)) {
      this.set(thing, false);
      // the server keeps the size, the day and the price of saving for a while, and gives them back
      this.messages.say('Removed from your wishlist.', { label: 'Undo', run: () => this.set({ ...thing, size: '' }, true) });
    } else {
      this.set(thing, true);
      this.messages.say('Saved to your wishlist.', { label: 'View', run: () => this.router.navigateByUrl('/wishlist') });
    }
  }

  /** Saves a thing, or takes it out. A size that is not said keeps the one that was saved before. */
  set(thing: Saving, saved: boolean): void {
    this.lists.add({
      method: 'PUT',
      path: `/api/shop/wishlist/${encodeURIComponent(thing.slug)}`,
      body: { colour: thing.colour, size: thing.size ?? '', saved, key: newKey() },
      answers: 'wishlist',
      wish: { id: wishId(thing.slug, thing.colour), saved },
      sets: true,
    });
  }

  /** "Move to cart": one of the kind leaves the wishlist and goes into the cart, in one step, and Undo moves it back. */
  move(row: WishRow, variant: number, size: string): void {
    this.lists.add({
      method: 'POST',
      path: `/api/shop/wishlist/${encodeURIComponent(row.slug)}/to-cart`,
      body: { colour: row.colour, size, quantity: 1, key: newKey() },
      answers: 'both',
      cart: { variant, quantity: this.cart.quantity(variant) + 1 },
      wish: { id: rowId(row), saved: false },
      sets: false,
    });
    this.messages.say('Moved to your cart.', { label: 'Undo', run: () => this.back(row, variant) });
  }

  /** One goes back from the cart to the wishlist, which keeps the day it was saved. */
  private back(row: WishRow, variant: number): void {
    this.lists.add({
      method: 'POST',
      path: `/api/shop/cart/${variant}/to-wishlist`,
      body: { quantity: 1, key: newKey() },
      answers: 'both',
      cart: { variant, quantity: Math.max(this.cart.quantity(variant) - 1, 0) },
      wish: { id: rowId(row), saved: true },
      sets: false,
    });
  }
}
