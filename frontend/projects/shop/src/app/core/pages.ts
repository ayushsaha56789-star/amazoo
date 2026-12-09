import { isPlatformBrowser } from '@angular/common';
import { afterNextRender, DOCUMENT, inject, Injector, PLATFORM_ID, Service, signal } from '@angular/core';
import {
  type ActivatedRouteSnapshot,
  NavigationEnd,
  type NavigationError,
  NavigationStart,
  RedirectCommand,
  type Route,
  Router,
  type ViewTransitionInfo,
} from '@angular/router';
import { calm, Messages } from 'ui';

import { PageErrors } from './page-errors';
import { injectWords } from '../words/t';

/**
 * What a navigation says about itself: "stay" changes the goods under the eyes of the person, so the page does not move.
 * "box" leads to the search box.
 */
export type How = 'stay' | 'box';

/** How one page becomes the next: the photo grows, the keyboard and the scroll position go along, trouble is explained. */
@Service()
export class Pages {
  private readonly words = injectWords();

  private readonly router = inject(Router);
  private readonly document = inject(DOCUMENT);
  private readonly injector = inject(Injector);
  private readonly messages = inject(Messages);
  private readonly errors = inject(PageErrors);
  private readonly browser = isPlatformBrowser(inject(PLATFORM_ID));

  /** The product whose photo grows into its page, or goes back into its card. */
  readonly photo = signal<string | null>(null);

  /** The product whose video grows out of the row on the first page, or goes back into it. */
  readonly film = signal<string | null>(null);

  /** True once another page of the shop was open before this one, so "Back" has somewhere to go. */
  readonly hasPast = signal(false);

  /** True while the search box is not on the screen, so the header offers a way to it. */
  readonly boxGone = signal(true);

  private started = false;
  private page: Route | null = null;
  private visit = 0;
  private backTo = 0;
  private how?: How;
  private readonly scrolled = new Map<number, number>();

  constructor() {
    if (!this.browser) return;
    this.keepScrollOnReload();
    this.router.events.subscribe((e) => {
      if (e instanceof NavigationStart) this.leave(e);
      else if (e instanceof NavigationEnd) this.arrive(e);
    });
  }

  begin({ transition, from, to }: ViewTransitionInfo): void {
    const old = deepest(from);
    // search words, filters and departments move the goods themselves
    if (calm() || old.routeConfig === deepest(to).routeConfig) {
      transition.skipTransition();
      return;
    }
    const left = old.params['slug'];
    if (left) this.photo.set(left);
    transition.finished.finally(() => {
      this.photo.set(null);
      this.film.set(null);
    });
  }

  /** A page could not be loaded. In the browser the person stays where they are. */
  trouble(error: NavigationError): RedirectCommand | void {
    // the page that could not be opened, as far as it was found
    this.errors.report(error.error, error.target?.root ?? null);
    if (this.browser && /dynamically imported module|Importing a module script/i.test(String(error.error))) {
      this.document.location.assign(error.url); // a newer version of the shop is online
    } else if (this.browser && this.started) {
      this.messages.say(this.words.t('We cannot reach the shop. Check your connection and try again.'));
    } else {
      return new RedirectCommand(this.router.parseUrl('/trouble'), { skipLocationChange: true });
    }
  }

  /** To the search box, from wherever the person is. */
  toBox(): void {
    if (this.box()) {
      scrollTo({ top: 0, behavior: 'instant' });
      this.box()?.focus({ preventScroll: true });
    } else {
      this.router.navigateByUrl('/', { info: 'box' satisfies How }).catch(() => undefined);
    }
  }

  private box(): HTMLInputElement | null {
    return this.document.querySelector('shop-box input');
  }

  private leave(e: NavigationStart): void {
    this.how = this.router.currentNavigation()?.extras.info as How | undefined;
    if (this.visit) this.scrolled.set(this.visit, scrollY);
    this.backTo = e.navigationTrigger === 'popstate' ? (e.restoredState?.navigationId ?? 0) : 0;
  }

  private arrive(e: NavigationEnd): void {
    const route = deepest(this.router.routerState.snapshot.root);
    const other = this.page !== route.routeConfig || !!route.params['slug'];
    const first = !this.started;
    const y = this.scrolled.get(this.backTo) ?? 0;
    this.visit = e.id;
    this.page = route.routeConfig;
    this.started = true;
    if (first) return;
    this.hasPast.set(true);
    const how = this.how;
    if (how === 'stay' && !other) return;
    // before the new page is photographed for the change, so the photo finds its card
    afterNextRender(
      {
        write: () => scrollTo({ top: y, behavior: 'instant' }),
        read: () => {
          const heading = other ? this.document.querySelector<HTMLElement>('main h1') : null;
          (how === 'box' ? this.box() : heading)?.focus({ preventScroll: true });
        },
      },
      { injector: this.injector },
    );
  }

  /** The shop puts the scroll position back itself, except after a reload: there the browser is better at it. */
  private keepScrollOnReload(): void {
    const own = () => (history.scrollRestoration = 'manual');
    if (this.document.readyState === 'complete') own();
    addEventListener('pageshow', own);
    addEventListener('pagehide', () => (history.scrollRestoration = 'auto'));
  }
}

function deepest(route: ActivatedRouteSnapshot): ActivatedRouteSnapshot {
  return route.firstChild ? deepest(route.firstChild) : route;
}
