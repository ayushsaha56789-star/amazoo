import { inject, Service } from '@angular/core';
import type { Picks } from 'ui';

import { API_BASE, Api, Refused } from './api';
import { Pin } from './pin';
import { injectWords } from '../words/t';

const PATIENCE = 10_000;

/**
 * Other things to look at: what the shop's team chose to go with a product, what other shoppers often bought in one
 * order with it, then more of its department.
 * Next to a product they are the same for everybody, so they are kept a minute like the page of the product, and come
 * along with it from the server. Next to the cart they are those of this browser's cart, which the server knows by its
 * cookie, so what is in a cart is never written in an address; they are asked for anew every time.
 */
@Service()
export class Picking {
  private readonly words = injectWords();

  private readonly api = inject(Api);
  private readonly base = inject(API_BASE);
  private readonly pin = inject(Pin);

  /** Next to a product on sale. */
  product(slug: string): Promise<Picks> {
    return this.api.get(this.path(`/products/${encodeURIComponent(slug)}/picks`));
  }

  /** Next to the cart of this browser: none while it is empty. */
  async cart(abort?: AbortSignal): Promise<Picks> {
    const late = AbortSignal.timeout(PATIENCE);
    let response: Response;
    try {
      response = await fetch(this.base + this.path('/cart/picks'), {
        headers: { accept: 'application/json' },
        cache: 'no-store',
        signal: abort ? AbortSignal.any([abort, late]) : late,
      });
    } catch {
      throw new Refused(
        0,
        this.words.t('We cannot reach the shop. Check your connection and try again.'),
      );
    }
    if (response.ok) return response.json();
    const problem: { detail?: string } = await response.json().catch(() => ({}));
    throw new Refused(
      response.status,
      problem.detail
        ? this.words.tx(problem.detail)
        : this.words.t('That did not work. Please try again.'),
    );
  }

  /** Prices and days are those for the PIN code of the person. */
  private path(path: string): string {
    const pin = this.pin.code();
    return `/api/shop${path}${pin ? `?${new URLSearchParams({ pin })}` : ''}`;
  }
}
