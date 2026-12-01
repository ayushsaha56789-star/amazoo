import { Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { Icon, type IconName, MessageBar } from 'ui';
import { filter, map } from 'rxjs';

import { Pages } from './core/pages';
import { takes } from './core/press';
import { Shop } from './core/shop';

const PLACES: { to: string; name: string; icon: IconName }[] = [
  { to: '/', name: 'Shop', icon: 'shop' },
  { to: '/videos', name: 'Videos', icon: 'play' },
  { to: '/wishlist', name: 'Wishlist', icon: 'heart' },
  { to: '/orders', name: 'Orders', icon: 'box' },
  { to: '/cart', name: 'Cart', icon: 'cart' },
];

/** The frame around every page: five places at the top, on the phone at the bottom. */
@Component({
  selector: 'shop-root',
  imports: [RouterOutlet, RouterLink, RouterLinkActive, Icon, MessageBar],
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

  protected toBox(event: MouseEvent): void {
    if (takes(event)) this.pages.toBox();
  }
}
