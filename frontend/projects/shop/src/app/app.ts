import { Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterOutlet } from '@angular/router';
import { Icon, type Language, MessageBar } from 'ui';
// its own entry, not the 'ui' barrel: it comes later, in a piece of its own (see app.html)
import { Theme } from 'ui/theme';
import { filter, map } from 'rxjs';

import { PriceSheet } from './alerts/price-sheet';
import { AlertSheet } from './alerts/sheet';
import { Drawer } from './cart/drawer';
import { Sizes } from './cart/sizes';
import { Account } from './core/account';
import { Alerts } from './core/alerts';
import { Cart } from './core/cart';
import { Languages } from './core/language';
import { Pages } from './core/pages';
import { takes } from './core/press';
import { PriceAlerts } from './core/price-alerts';
import { Shop } from './core/shop';
import { Where } from './core/where';
import { Wishlist } from './core/wishlist';
import { placesFor } from './menu';
import { WhereSheet } from './where/sheet';
import { injectWords, T } from './words/t';

/** "/orders/123-456-789" is within "/orders", and "/orders?x" too, but "/ordersx" is not. */
function within(url: string, place: string): boolean {
  return url === place || (url.startsWith(place) && '/?#'.includes(url[place.length]));
}

/** The frame around every page: the places at the top, on the phone at the bottom, and signing in at the top. */
@Component({
  selector: 'shop-root',
  imports: [RouterOutlet, RouterLink, Icon, MessageBar, Theme, Drawer, Sizes, AlertSheet, PriceSheet, WhereSheet, T],
  templateUrl: './app.html',
  styleUrl: './app.css',
})
export class App {
  protected readonly words = injectWords();
  private readonly router = inject(Router);
  private readonly url = toSignal(
    this.router.events.pipe(
      filter((e) => e instanceof NavigationEnd),
      map((e) => e.urlAfterRedirects),
    ),
    { initialValue: '' },
  );

  protected readonly shop = inject(Shop);
  protected readonly pages = inject(Pages);
  protected readonly busy = computed(() => this.router.currentNavigation() !== null);
  /** "Videos" only while some product has a film. */
  protected readonly places = computed(() => placesFor(this.shop.info()?.films ?? false));
  protected readonly name = computed(() => this.shop.info()?.name ?? 'Shop');
  protected readonly departments = computed(() => this.shop.info()?.departments ?? []);
  /** Where the things go, at the top of every page. */
  protected readonly where = inject(Where);
  /** The goods belong to the shop, so the first place stays marked there. */
  protected readonly inShop = computed(() => /^\/($|[?#]|c\/|p\/|search)/.test(this.url()));
  /**
   * The place in the menu that the page belongs to: one order belongs to the orders. Marked from the address, as
   * RouterLinkActive takes away an aria-current it did not set itself when the address changes within a place.
   */
  protected readonly place = computed(() =>
    this.inShop() ? '/' : (this.places().find((p) => p.to !== '/' && within(this.url(), p.to))?.to ?? null),
  );
  protected readonly onAccount = computed(() => within(this.url(), '/account'));

  /** The videos fill the screen. */
  protected readonly full = computed(() => this.url().startsWith('/videos'));

  /** The way to the search box is called what it is, followed by the words it shows on a wide screen. */
  protected readonly findName = computed(() => `${this.words.t('Search')}, ${this.words.t('Say it in your own words')}`);

  protected readonly cart = inject(Cart);
  protected readonly onCart = computed(() => /^\/cart($|[?#])/.test(this.url()));
  protected readonly cartName = computed(() => {
    const n = this.cart.count();
    return n ? (n === 1 ? this.words.t('Cart, 1 thing') : this.words.t('Cart, {n} things', { n })) : null;
  });

  protected readonly account = inject(Account);
  protected readonly alerts = inject(Alerts);
  protected readonly prices = inject(PriceAlerts);

  protected readonly wishlist = inject(Wishlist);
  protected readonly wishlistName = computed(() => {
    const n = this.wishlist.count();
    return n ? (n === 1 ? this.words.t('Wishlist, 1 thing') : this.words.t('Wishlist, {n} things', { n })) : null;
  });

  /** The languages the shop speaks, each named in its own words. */
  protected readonly languages: readonly { code: Language; name: string }[] = [
    { code: 'hi', name: 'हिंदी' },
    { code: 'en', name: 'English' },
  ];
  private readonly language = inject(Languages);

  /** Another language loads the page again in it; the one spoken now does nothing. */
  protected choose(language: Language): void {
    if (language !== this.words.language()) this.language.choose(language);
  }

  protected toBox(event: MouseEvent): void {
    if (takes(event)) this.pages.toBox();
  }

  /**
   * "Cart" opens the cart over the page, so the shopping goes on where it was. The cart is a page of its own too: for
   * a link opened in a new tab, and for coming back to it.
   */
  protected toCart(event: MouseEvent): void {
    if (takes(event) && !this.onCart()) this.cart.open.set(true);
  }
}
