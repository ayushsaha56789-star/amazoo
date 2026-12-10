import type { Routes } from '@angular/router';

import { owners, sellers, signedIn, signedOut, working } from './core/guards';
import { MENU } from './core/menu';
import { PANEL, SELLER_PANEL } from './core/panel';

/** Signing in is open to everybody; everything else needs both steps, and the places of the menu come from MENU. */
export const routes: Routes = [
  {
    path: 'sign-in',
    title: 'Sign in · Admin',
    canActivate: [signedOut],
    loadComponent: () => import('./sign-in/sign-in-page').then((m) => m.SignInPage),
  },
  {
    path: 'invitation',
    title: 'Your link · Admin',
    loadComponent: () => import('./sign-in/invitation-page').then((m) => m.InvitationPage),
  },
  {
    path: '',
    canActivateChild: [signedIn],
    children: [
      {
        path: '',
        pathMatch: 'full',
        title: 'Admin',
        loadComponent: () => import('./overview/overview').then((m) => m.Overview),
      },
      {
        path: 'account',
        title: 'Your account · Admin',
        loadComponent: () => import('./account/account-page').then((m) => m.AccountPage),
      },
      {
        // a seller's own page, their own products, prices and stock on the same pages as the shop's staff use, and the
        // orders that hold their things, and what the shop paid them
        path: 'seller',
        canActivate: [sellers],
        providers: [{ provide: PANEL, useValue: SELLER_PANEL }],
        children: [
          {
            path: '',
            title: 'Your seller account · Admin',
            loadComponent: () => import('./seller/seller-page').then((m) => m.SellerPage),
          },
          {
            path: 'products',
            title: 'Your products · Admin',
            loadChildren: () => import('./products/routes').then((m) => m.PRODUCTS),
          },
          {
            path: 'stock',
            title: 'Your stock and prices · Admin',
            loadComponent: () => import('./stock/stock-page').then((m) => m.StockPage),
          },
          {
            path: 'orders',
            title: 'Your orders · Admin',
            loadComponent: () => import('./seller/seller-orders-page').then((m) => m.SellerOrdersPage),
          },
          {
            path: 'payouts',
            title: 'Your payouts · Admin',
            loadComponent: () => import('./seller/seller-payouts-page').then((m) => m.SellerPayoutsPage),
          },
          {
            path: 'payouts/:id',
            title: 'Payout statement · Admin',
            loadComponent: () => import('./payouts/statement-page').then((m) => m.StatementPage),
          },
        ],
      },
      ...MENU.map((place) => ({
        path: place.path,
        title: `${place.label} · Admin`,
        canActivate: place.owners ? [owners] : place.work ? [working(place.work)] : [],
        loadChildren: async () => {
          const page = await place.load();
          return Array.isArray(page) ? page : [{ path: '', component: page }];
        },
      })),
      {
        path: '**',
        title: 'Not here · Admin',
        loadComponent: () => import('./missing').then((m) => m.Missing),
      },
    ],
  },
];
