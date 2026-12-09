import type { Routes } from '@angular/router';

import { owners, sellers, signedIn, signedOut, working } from './core/guards';
import { MENU } from './core/menu';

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
        path: 'seller',
        title: 'Your seller account · Admin',
        canActivate: [sellers],
        loadComponent: () => import('./seller/seller-page').then((m) => m.SellerPage),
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
