import { Component, computed, effect, type ElementRef, inject, untracked, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { MessageBar, Messages, Theme } from 'ui';
import { filter, skip } from 'rxjs';

import { MENU } from './core/menu';
import { Server } from './core/server';
import { Staff } from './core/staff';

/** The frame around every page of the admin website: who is signed in, and the places this person may open. */
@Component({
  selector: 'admin-root',
  imports: [RouterOutlet, RouterLink, RouterLinkActive, MessageBar, Theme],
  templateUrl: './app.html',
  styleUrl: './app.css',
})
export class App {
  protected readonly staff = inject(Staff);
  private readonly server = inject(Server);
  private readonly router = inject(Router);
  private readonly messages = inject(Messages);
  private readonly main = viewChild.required<ElementRef<HTMLElement>>('main');

  /** A seller sees only their own page, products, orders and payouts; the staff see the shop's work that is theirs. */
  protected readonly places = computed(() =>
    this.staff.seller()
      ? [
          { path: '/seller', label: 'Your seller account' },
          { path: '/seller/products', label: 'Your products' },
          { path: '/seller/stock', label: 'Stock and prices' },
          { path: '/seller/orders', label: 'Your orders' },
          { path: '/seller/payouts', label: 'Your payouts' },
        ]
      : [
          { path: '/', label: 'Overview' },
          ...MENU.filter((p) => (!p.owners || this.staff.owner()) && (!p.work || this.staff.may(p.work))).map((p) => ({
            path: `/${p.path}`,
            label: p.label,
          })),
        ],
  );

  constructor() {
    effect(() => {
      if (this.server.gone()) untracked(() => void this.again());
    });
    // a new page: screen readers start reading at its top, and the Tab key goes on from there
    this.router.events
      .pipe(
        filter((e) => e instanceof NavigationEnd),
        skip(1),
        takeUntilDestroyed(),
      )
      .subscribe(() => this.main().nativeElement.focus({ preventScroll: true }));
  }

  /** The server no longer knows this browser, for example after a new password on another device. */
  private async again(): Promise<void> {
    const me = await this.staff.load().catch(() => null);
    if (me?.stage === 'IN') return;
    const back = this.router.url;
    await this.router.navigate(['/sign-in'], { queryParams: back === '/' ? {} : { back } });
    this.messages.say('Please sign in again.');
  }
}
