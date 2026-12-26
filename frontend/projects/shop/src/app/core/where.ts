import { inject, linkedSignal, Service, signal } from '@angular/core';
import type { Place } from 'ui';

import { Shop } from './shop';

/**
 * Where the things go: the place of the PIN code the person gave, or the shop's own area until they give one. Every
 * price and delivery day on the pages is for this place. "Deliver to" at the top shows it, and opens the sheet to
 * change it (where/sheet.ts).
 */
@Service()
export class Where {
  private readonly shop = inject(Shop);

  /** The place the prices are for, as the server named it; a PIN code checked on a product's page changes it too. */
  readonly place = linkedSignal<Place | null>(() => this.shop.info()?.place ?? null);

  /** The sheet to change the place is open. */
  readonly asking = signal(false);
}
