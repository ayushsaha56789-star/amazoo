import { computed, inject, InjectionToken, type Signal } from '@angular/core';

import { type Role, Staff } from './staff';

/**
 * Whose products the product and stock pages show: the shop's staff see every product, a seller only their own. The same
 * pages serve both, on other addresses of the server and of this website.
 */
export interface Panel {
  /** The server's addresses: /api/admin for the shop's staff, /api/seller for a seller. */
  readonly api: string;
  /** Where this website shows the products and the stock. */
  readonly products: string;
  readonly stock: string;
  /** A seller's own products: what goes well with a product and the departments stay the shop's work. */
  readonly seller: boolean;
}

export const SHOP_PANEL: Panel = { api: '/api/admin', products: '/products', stock: '/stock', seller: false };

export const SELLER_PANEL: Panel = {
  api: '/api/seller',
  products: '/seller/products',
  stock: '/seller/stock',
  seller: true,
};

/** The shop's staff, unless the seller's pages give SELLER_PANEL. */
export const PANEL = new InjectionToken<Panel>('Panel', { providedIn: 'root', factory: () => SHOP_PANEL });

/** Whether this person may do this work here: a seller does all the work on their own products. */
export function mayHere(work: Role): Signal<boolean> {
  const panel = inject(PANEL);
  const staff = inject(Staff);
  return computed(() => panel.seller || staff.may(work));
}
