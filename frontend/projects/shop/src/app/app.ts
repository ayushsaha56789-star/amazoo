import { Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { Icon, type IconName, MessageBar } from 'ui';
import { filter, map } from 'rxjs';

import { AlertSheet } from './alerts/sheet';
import { Drawer } from './cart/drawer';
import { Sizes } from './cart/sizes';
import { Account } from './core/account';
import { Alerts } from './core/alerts';
import { Cart } from './core/cart';
import { Pages } from './core/pages';
import { takes } from './core/press';
import { Shop } from './core/shop';
import { Wishlist } from './core/wishlist';

const PLACES: { to: string; name: string; icon: IconName }[] = [
  { to: '/', name: 'Shop', icon: 'shop' },
  { to: '/videos', name: 'Videos', icon: 'play' },
  { to: '/wishlist', name: 'Wishlist', icon: 'heart' },
  { to: '/orders', name: 'Orders', icon: 'box' },
  { to: '/cart', name: 'Cart', icon: 'cart' },
];

/** The frame around every page: five places at the top, on the phone at the bottom, and signing in at the top. */
@Component({
  selector: 'shop-root',
  imports: [RouterOutlet, RouterLink, RouterLinkActive, Icon, MessageBar, Drawer, Sizes, AlertSheet],
  templateUrl: './app.html',
  styleUrl: './app.css',
})
export class App {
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
  protected readonly places = PLACES;
  protected readonly name = computed(() => this.shop.info()?.name ?? 'Shop');
  /** The goods belong to the shop, so the first place stays marked there. */
  protected readonly inShop = computed(() => /^\/($|[?#]|c\/|p\/|search)/.test(this.url()));

  /** The videos fill the screen. */
  protected readonly full = computed(() => this.url().startsWith('/videos'));

  protected readonly cart = inject(Cart);
  protected readonly onCart = computed(() => /^\/cart($|[?#])/.test(this.url()));
  protected readonly cartName = computed(() => {
    const n = this.cart.count();
    return n ? `Cart, ${n} ${n === 1 ? 'thing' : 'things'}` : null;
  });

  protected readonly account = inject(Account);
  protected readonly alerts = inject(Alerts);

  protected readonly wishlist = inject(Wishlist);
  protected readonly wishlistName = computed(() => {
    const n = this.wishlist.count();
    return n ? `Wishlist, ${n} ${n === 1 ? 'thing' : 'things'}` : null;
  });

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
