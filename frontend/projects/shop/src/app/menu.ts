import type { IconName } from 'ui';

import type { Key } from './words/t';

/** A place in the menu at the top, on the phone at the bottom. */
export interface MenuPlace {
  to: string;
  /** Its name in English, which also finds its Hindi: a name without Hindi does not build. */
  name: Key;
  icon: IconName;
}

const PLACES: MenuPlace[] = [
  { to: '/', name: 'Shop', icon: 'shop' },
  { to: '/videos', name: 'Videos', icon: 'play' },
  { to: '/wishlist', name: 'Wishlist', icon: 'heart' },
  { to: '/orders', name: 'Orders', icon: 'box' },
  { to: '/cart', name: 'Cart', icon: 'cart' },
];

/**
 * The places of the menu. "Videos" is there only while some product on sale has a film, so it never opens on an empty
 * page, and it comes back by itself with the first film.
 */
export function placesFor(films: boolean): MenuPlace[] {
  return films ? PLACES : PLACES.filter((p) => p.to !== '/videos');
}
