import { inject } from '@angular/core';
import { type CanActivateChildFn, type CanActivateFn, Router } from '@angular/router';

import { type Role, Staff } from './staff';

/** Where to go after signing in: only addresses of this website, and never back to signing in. */
export const backTo = (wanted: unknown): string =>
  typeof wanted === 'string' && /^\/(?![/\\])/.test(wanted) && !/^\/(sign-in|invitation)\b/.test(wanted) ? wanted : '/';

/** A seller opens only their own page and their account. */
export const sellerMayOpen = (url: string): boolean => /^\/(seller|account)(?=[/?#]|$)/.test(url);

/**
 * Everything but signing in needs both steps done. Who has not, signs in first and then comes back here. A seller goes
 * to their own page from everywhere else.
 */
export const signedIn: CanActivateChildFn = async (_route, state) => {
  const staff = inject(Staff);
  const router = inject(Router);
  const me = staff.me() ?? (await staff.load().catch(() => null));
  if (me?.stage === 'IN') return !staff.seller() || sellerMayOpen(state.url) || router.parseUrl('/seller');
  return router.createUrlTree(['/sign-in'], { queryParams: state.url === '/' ? {} : { back: state.url } });
};

/** Who is signed in already has nothing to do on the page for signing in. */
export const signedOut: CanActivateFn = async (route) => {
  const staff = inject(Staff);
  const router = inject(Router);
  const me = staff.me() ?? (await staff.load().catch(() => null));
  return me?.stage === 'IN' ? router.parseUrl(backTo(route.queryParamMap.get('back'))) : true;
};

/** A place for one kind of work, such as the orders for who packs them; or for any of a few kinds. */
export const working =
  (work: Role | readonly Role[]): CanActivateFn =>
  () =>
    inject(Staff).may(work) || inject(Router).createUrlTree(['/']);

/** The page of a seller is only for sellers. */
export const sellers: CanActivateFn = () => inject(Staff).seller() || inject(Router).createUrlTree(['/']);

/** The staff and the log are only for owners. */
export const owners: CanActivateFn = () => inject(Staff).owner() || inject(Router).createUrlTree(['/']);
