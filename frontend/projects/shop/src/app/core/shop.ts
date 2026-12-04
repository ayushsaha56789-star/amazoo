import { inject, Service, signal } from '@angular/core';
import type { Help, Place, ProductPage, Reels, ShopInfo, Wall } from 'ui';

import { address, type Asked } from '../search/asked';
import { Api } from './api';
import { Pin } from './pin';

/** What is on the wall, and how many pages of it. */
export interface Goods extends Wall {
  pages: number;
}

/** The videos, from the one of the product that was asked for, and how many pages of them. */
export interface Feed extends Reels {
  start: string | null;
  pages: number;
}

/** Everything the shop asks the server for. Prices and days always come for the PIN code of the person. */
@Service()
export class Shop {
  private readonly api = inject(Api);
  private readonly pin = inject(Pin);

  /** Name, departments and delivery rules. Empty only when the server could not be reached. */
  readonly info = signal<ShopInfo | null>(null);

  private readonly told = new Set<string>();

  async start(): Promise<void> {
    await this.api.get<ShopInfo>(this.path('')).then(
      (info) => this.info.set(info),
      () => undefined,
    );
  }

  /** The goods that were asked for: the first page, and as many more as the person has opened. */
  async wall(asked: Asked, department?: string, pages = 1): Promise<Goods> {
    const exact = asked.exact ? 'true' : '';
    const all = await Promise.all(
      Array.from({ length: pages }, (_, page) =>
        this.api.get<Wall>(
          this.path('/products', { department, ...address(asked), exact, page: page ? String(page) : '' }),
        ),
      ),
    );
    const cards = new Map(all.flatMap((w) => w.cards).map((c) => [c.slug, c]));
    return { ...all[0], cards: [...cards.values()], more: all[pages - 1].more, pages };
  }

  /** Words that found nothing. Only the words are told, so the shop can learn them. */
  missed(q: string): void {
    if (this.told.has(q)) return;
    this.told.add(q);
    this.api.tell('/api/shop/missed', { q });
  }

  product(slug: string): Promise<ProductPage> {
    return this.api.get(this.productPath(slug));
  }

  prepareProduct(slug: string): void {
    this.api.prepare(this.productPath(slug));
  }

  async videos(start: string | null = null, pages = 1): Promise<Feed> {
    const all = await Promise.all(
      Array.from({ length: pages }, (_, page) =>
        this.api.get<Reels>(this.path('/videos', { start, page: page ? String(page) : '' })),
      ),
    );
    const reels = new Map(all.flatMap((v) => v.reels).map((r) => [r.card.slug, r]));
    return { reels: [...reels.values()], more: all[pages - 1].more, start, pages };
  }

  /** Who sells and how to reach a person, for the help page. */
  help(): Promise<Help> {
    return this.api.get('/api/shop/help');
  }

  place(pin: string): Promise<Place> {
    return this.api.get(`/api/shop/places/${encodeURIComponent(pin)}`);
  }

  private productPath(slug: string): string {
    return this.path(`/products/${encodeURIComponent(slug)}`);
  }

  private path(path: string, query: Record<string, string | string[] | null | undefined> = {}): string {
    const all = Object.entries({ ...query, pin: this.pin.code() }).flatMap(([name, value]) =>
      [value ?? []].flat().flatMap((one) => (one ? [[name, one]] : [])),
    );
    return `/api/shop${path}${all.length ? `?${new URLSearchParams(all)}` : ''}`;
  }
}
