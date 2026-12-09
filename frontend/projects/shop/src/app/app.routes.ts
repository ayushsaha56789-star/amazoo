import { inject } from '@angular/core';
import {
  type ActivatedRouteSnapshot,
  type ResolveFn,
  Router,
  type Routes,
  type UrlMatchResult,
  type UrlSegment,
} from '@angular/router';
import type { Help, ProductPage, Reel, SellerPage, SharedList } from 'ui';

import { Account } from './core/account';
import { Api, Refused } from './core/api';
import { sharedList } from './core/sharing';
import { type Feed, type Goods, Shop } from './core/shop';
import { Home } from './home/home';
import { asked, searching } from './search/asked';
import { injectWords, type Key, w } from './words/t';

/** The front page and the departments are one page: the goods move to their new places in place of a new page. */
export function goods(segments: UrlSegment[]): UrlMatchResult | null {
  if (!segments.length) return { consumed: [] };
  const [first, second] = segments;
  return segments.length === 2 && first.path === 'c' ? { consumed: segments, posParams: { department: second } } : null;
}

/** All videos, and the videos from the one of a product, are one page. */
export function videos(segments: UrlSegment[]): UrlMatchResult | null {
  const [first, film] = segments;
  if (first?.path !== 'videos' || segments.length > 2) return null;
  return { consumed: segments, posParams: film ? { film } : {} };
}

/** Coming back shows as many goods as were there before. */
const wall: ResolveFn<Goods | null> = (route) => {
  const { pages } = before();
  return orNothing(inject(Shop).wall(asked(route.queryParamMap), route.params['department'], pages));
};

/** The row of videos on the first page. The page is complete without it. */
const strip: ResolveFn<Reel[]> = (route) =>
  route.params['department'] || searching(asked(route.queryParamMap))
    ? []
    : inject(Shop)
        .videos()
        .then((v) => v.reels.slice(0, 6))
        .catch(() => []);

/** Coming back shows the same videos in the same order, although the address now names another one. */
const feed: ResolveFn<Feed> = (route) => {
  const { start = route.params['film'], pages } = before();
  return inject(Shop).videos(start, pages);
};

/** What a page wrote down about itself before it was left. Nothing for a page that is new. */
function before(): { pages?: number; start?: string | null } {
  const way = inject(Router).currentNavigation();
  return (way?.trigger === 'popstate' && way.extras.state) || {};
}

const wallTitle: ResolveFn<string> = (route) => {
  const info = inject(Shop).info();
  const department = info?.departments.find((d) => d.slug === route.params['department']);
  return [asked(route.queryParamMap).q, department?.name, info?.name ?? 'Shop'].filter(Boolean).join(' - ');
};

const help: ResolveFn<Help> = () => inject(Shop).help();

const product: ResolveFn<ProductPage | null> = (route) => orNothing(inject(Shop).product(route.params['slug']));

const productTitle: ResolveFn<string> = (route) => {
  const shop = inject(Shop);
  const name = shop.info()?.name ?? 'Shop';
  return orNothing(shop.product(route.params['slug'])).then((p) => (p ? `${p.name} - ${name}` : name));
};

/** The wishlist a link shows. Null for a link that shows nothing any more. */
const list: ResolveFn<SharedList | null> = (route) =>
  orNothing(inject(Api).get<SharedList>(sharedList(route.params['token'])));

/** "Diwali gifts - Amazoo": the name its owner gave the list. */
const listTitle: ResolveFn<string> = (route) => {
  const name = inject(Shop).info()?.name ?? 'Shop';
  const words = injectWords();
  return orNothing(inject(Api).get<SharedList>(sharedList(route.params['token']))).then(
    (l) => `${l ? l.title || words.t('A wishlist') : words.t('Not shared any more')} - ${name}`,
  );
};

/** What is not there any more is shown as a page of its own. Everything else is trouble and stops here. */
function orNothing<T>(answer: Promise<T>): Promise<T | null> {
  return answer.catch((e) => {
    if (e instanceof Refused && (e.status === 404 || e.status === 422)) return null;
    throw e;
  });
}

/** "Your orders - Amazoo", in the language the shop speaks. */
const titled =
  (title: Key): ResolveFn<string> =>
  () =>
    `${injectWords().t(title)} - ${inject(Shop).info()?.name ?? 'Shop'}`;

/** "Sell on Amazoo": the name of the shop is in the title once. */
const sellTitle: ResolveFn<string> = () =>
  injectWords().t('Sell on {shop}', { shop: inject(Shop).info()?.name ?? 'the shop' });

/** Another business that sells on the shop. Null for a number the shop does not know, and for the shop itself. */
const seller: ResolveFn<SellerPage | null> = (route) =>
  orNothing(inject(Api).get<SellerPage>(`/api/shop/sellers/${route.params['id']}`));

/** "Test Crafts - Amazoo": the seller's name, as shoppers see it. */
const sellerTitle: ResolveFn<string> = (route) => {
  const name = inject(Shop).info()?.name ?? 'Shop';
  const words = injectWords();
  return orNothing(inject(Api).get<SellerPage>(`/api/shop/sellers/${route.params['id']}`)).then(
    (s) => `${s ? s.name : words.t('Not found')} - ${name}`,
  );
};

/** The page itself keeps it right when the person signs in or out on it. */
const accountTitle: ResolveFn<string> = () => {
  const words = injectWords();
  return `${inject(Account).signedIn() ? words.t('Your account') : words.t('Sign in')} - ${inject(Shop).info()?.name ?? 'Shop'}`;
};

/** "Order 123-456-789 - Amazoo": the number is in the address. */
const orderTitle: ResolveFn<string> = (route) =>
  `${injectWords().t('Order {number}', { number: route.params['number'] })} - ${inject(Shop).info()?.name ?? 'Shop'}`;

/** "Complaint C-123456 - Amazoo": the number is in the address. */
const complaintTitle: ResolveFn<string> = (route) =>
  `${injectWords().t('Complaint {number}', { number: route.params['number'] })} - ${inject(Shop).info()?.name ?? 'Shop'}`;

export const routes: Routes = [
  {
    matcher: goods,
    component: Home,
    resolve: { wall, strip, asked: (route: ActivatedRouteSnapshot) => asked(route.queryParamMap) },
    title: wallTitle,
    runGuardsAndResolvers: 'pathParamsOrQueryParamsChange',
  },
  {
    path: 'p/:slug',
    loadComponent: () => import('./product/product').then((m) => m.Product),
    resolve: { product },
    title: productTitle,
  },
  {
    matcher: videos,
    loadComponent: () => import('./videos/videos').then((m) => m.Videos),
    resolve: { feed },
    title: titled(w('Videos')),
  },
  {
    path: 'wishlist',
    loadComponent: () => import('./wishlist/page').then((m) => m.WishlistScreen),
    title: titled(w('Wishlist')),
  },
  {
    path: 'list/:token',
    loadComponent: () => import('./wishlist/shared').then((m) => m.SharedListScreen),
    resolve: { list },
    title: listTitle,
  },
  {
    path: 'orders',
    loadComponent: () => import('./orders/list-page').then((m) => m.OrdersScreen),
    title: titled(w('Your orders')),
  },
  {
    path: 'orders/:number',
    loadComponent: () => import('./orders/order-page').then((m) => m.OrderScreen),
    title: orderTitle,
  },
  {
    path: 'complaints',
    loadComponent: () => import('./complaints/list-page').then((m) => m.ComplaintsScreen),
    title: titled(w('Your complaints')),
  },
  {
    path: 'complaints/new',
    loadComponent: () => import('./complaints/new-page').then((m) => m.NewComplaintScreen),
    title: titled(w('Make a complaint')),
  },
  {
    path: 'complaints/:number',
    loadComponent: () => import('./complaints/complaint-page').then((m) => m.ComplaintScreen),
    title: complaintTitle,
  },
  {
    path: 'reviews',
    loadComponent: () => import('./reviews/list-page').then((m) => m.MyReviewsScreen),
    title: titled(w('Your reviews')),
  },
  {
    path: 'review/:slug',
    loadComponent: () => import('./reviews/write-page').then((m) => m.WriteReviewScreen),
    title: titled(w('Write a review')),
  },
  { path: 'cart', loadComponent: () => import('./cart/page').then((m) => m.CartScreen), title: titled(w('Cart')) },
  {
    path: 'checkout',
    loadComponent: () => import('./checkout/page').then((m) => m.CheckoutScreen),
    title: titled(w('Checkout')),
  },
  {
    path: 'account',
    loadComponent: () => import('./account/page').then((m) => m.AccountScreen),
    title: accountTitle,
  },
  {
    path: 'account/delete',
    loadComponent: () => import('./account/delete').then((m) => m.DeleteScreen),
    title: titled(w('Delete your account')),
  },
  {
    path: 'help',
    loadComponent: () => import('./pages/help').then((m) => m.HelpScreen),
    resolve: { help },
    title: titled(w('Help and contact')),
  },
  {
    path: 'returns',
    loadComponent: () => import('./pages/returns').then((m) => m.ReturnsScreen),
    title: titled(w('Delivery and returns')),
  },
  {
    path: 'terms',
    loadComponent: () => import('./pages/terms').then((m) => m.TermsScreen),
    resolve: { help },
    title: titled(w('Terms of use')),
  },
  {
    path: 'privacy',
    loadComponent: () => import('./pages/privacy').then((m) => m.PrivacyScreen),
    resolve: { help },
    title: titled(w('Privacy')),
  },
  {
    path: 'how-we-sort',
    loadComponent: () => import('./pages/sorting').then((m) => m.SortingScreen),
    title: titled(w('How we sort search results')),
  },
  {
    path: 'sell',
    loadComponent: () => import('./sell/page').then((m) => m.SellScreen),
    title: sellTitle,
  },
  {
    path: 'seller/:id',
    loadComponent: () => import('./sell/seller').then((m) => m.SellerScreen),
    resolve: { seller },
    title: sellerTitle,
  },
  {
    path: 'app',
    loadComponent: () => import('./pages/app').then((m) => m.GetTheApp),
    title: titled(w('Get the app')),
  },
  {
    path: 'trouble',
    loadComponent: () => import('./pages/trouble').then((m) => m.Trouble),
    title: titled(w('Please try again')),
  },
  {
    path: '**',
    loadComponent: () => import('./pages/missing').then((m) => m.Missing),
    title: titled(w('Not found')),
  },
];
