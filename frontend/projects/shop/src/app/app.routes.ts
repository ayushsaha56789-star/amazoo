import { inject } from '@angular/core';
import {
  type ActivatedRouteSnapshot,
  type ResolveFn,
  Router,
  type Routes,
  type UrlMatchResult,
  type UrlSegment,
} from '@angular/router';
import type { ProductPage } from 'ui';

import { Refused } from './core/api';
import { type Goods, Shop } from './core/shop';
import { Home } from './home/home';
import { asked } from './search/asked';

/** The front page and the departments are one page: the goods move to their new places in place of a new page. */
export function goods(segments: UrlSegment[]): UrlMatchResult | null {
  if (!segments.length) return { consumed: [] };
  const [first, second] = segments;
  return segments.length === 2 && first.path === 'c' ? { consumed: segments, posParams: { department: second } } : null;
}

/** Coming back shows as many goods as were there before. */
const wall: ResolveFn<Goods | null> = (route) => {
  const way = inject(Router).currentNavigation();
  const pages = way?.trigger === 'popstate' ? (way.extras.state?.['pages'] ?? 1) : 1;
  return orNothing(inject(Shop).wall(asked(route.queryParamMap), route.params['department'], pages));
};

const wallTitle: ResolveFn<string> = (route) => {
  const info = inject(Shop).info();
  const department = info?.departments.find((d) => d.slug === route.params['department']);
  return [asked(route.queryParamMap).q, department?.name, info?.name ?? 'Shop'].filter(Boolean).join(' - ');
};

const product: ResolveFn<ProductPage | null> = (route) => orNothing(inject(Shop).product(route.params['slug']));

const productTitle: ResolveFn<string> = (route) => {
  const shop = inject(Shop);
  const name = shop.info()?.name ?? 'Shop';
  return orNothing(shop.product(route.params['slug'])).then((p) => (p ? `${p.name} - ${name}` : name));
};

/** What is not there any more is shown as a page of its own. Everything else is trouble and stops here. */
function orNothing<T>(answer: Promise<T>): Promise<T | null> {
  return answer.catch((e) => {
    if (e instanceof Refused && (e.status === 404 || e.status === 422)) return null;
    throw e;
  });
}

const titled =
  (title: string): ResolveFn<string> =>
  () =>
    `${title} - ${inject(Shop).info()?.name ?? 'Shop'}`;

const soon = () => import('./pages/soon').then((m) => m.Soon);

export const routes: Routes = [
  {
    matcher: goods,
    component: Home,
    resolve: { wall, asked: (route: ActivatedRouteSnapshot) => asked(route.queryParamMap) },
    title: wallTitle,
    runGuardsAndResolvers: 'pathParamsOrQueryParamsChange',
  },
  {
    path: 'p/:slug',
    loadComponent: () => import('./product/product').then((m) => m.Product),
    resolve: { product },
    title: productTitle,
  },
  { path: 'videos', loadComponent: soon, title: titled('Videos'), data: { page: 'videos' } },
  { path: 'wishlist', loadComponent: soon, title: titled('Wishlist'), data: { page: 'wishlist' } },
  { path: 'orders', loadComponent: soon, title: titled('Orders'), data: { page: 'orders' } },
  { path: 'cart', loadComponent: soon, title: titled('Cart'), data: { page: 'cart' } },
  {
    path: 'trouble',
    loadComponent: () => import('./pages/trouble').then((m) => m.Trouble),
    title: titled('Please try again'),
  },
  {
    path: '**',
    loadComponent: () => import('./pages/missing').then((m) => m.Missing),
    title: titled('Not found'),
  },
];
