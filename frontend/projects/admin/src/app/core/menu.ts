import type { Routes } from '@angular/router';
import type { Type } from '@angular/core';

import type { Role } from './staff';

/** One place in the menu of the admin website. */
export interface Place {
  /** The address after the first slash, for example "staff". */
  path: string;
  /** The word in the menu, and in the name of the browser tab. */
  label: string;
  /** Only owners see it. Without it everybody signed in sees the place, and each page shows only the changes the
   * person may make: ask inject(Staff).may('PRODUCTS') and the like. */
  owners?: boolean;
  /** Only who has this work sees it (owners have every work), such as the orders, with shoppers' addresses on them.
   * A list: who has any one of these kinds of work. */
  work?: Role | readonly Role[];
  /** The page, or the routes of a place with several pages (the first with path ''), loaded when first opened. */
  load: () => Promise<Type<unknown> | Routes>;
}

/** The places of the admin website, in the order of the menu. The routes are made from this list too. */
export const MENU: readonly Place[] = [
  { path: 'orders', label: 'Orders', work: 'PACKING', load: () => import('../orders/routes').then((m) => m.ORDERS) },
  {
    path: 'returns',
    label: 'Returns',
    work: ['PACKING', 'MONEY'],
    load: () => import('../returns/routes').then((m) => m.RETURNS),
  },
  { path: 'cash', label: 'Cash', work: 'MONEY', load: () => import('../cash/cash-page').then((m) => m.CashPage) },
  {
    path: 'payments',
    label: 'Online payments',
    work: 'MONEY',
    load: () => import('../payments/payments-page').then((m) => m.PaymentsPage),
  },
  {
    path: 'payouts',
    label: 'Payouts to sellers',
    work: 'MONEY',
    load: () => import('../payouts/routes').then((m) => m.PAYOUTS),
  },
  {
    path: 'complaints',
    label: 'Complaints',
    work: 'ANSWERS',
    load: () => import('../complaints/routes').then((m) => m.COMPLAINTS),
  },
  {
    path: 'reviews',
    label: 'Reviews',
    work: 'ANSWERS',
    load: () => import('../reviews/routes').then((m) => m.REVIEWS),
  },
  { path: 'products', label: 'Products', load: () => import('../products/routes').then((m) => m.PRODUCTS) },
  { path: 'stock', label: 'Stock and prices', load: () => import('../stock/stock-page').then((m) => m.StockPage) },
  { path: 'coupons', label: 'Coupons', load: () => import('../coupons/coupons-page').then((m) => m.CouponsPage) },
  {
    path: 'departments',
    label: 'Departments',
    load: () => import('../departments/departments-page').then((m) => m.DepartmentsPage),
  },
  { path: 'search', label: 'Search', load: () => import('../search/search-page').then((m) => m.SearchPage) },
  { path: 'shop', label: 'Shop details', owners: true, load: () => import('../shop/shop-page').then((m) => m.ShopPage) },
  {
    path: 'delivery',
    label: 'Where we deliver',
    owners: true,
    load: () => import('../delivery/delivery-page').then((m) => m.DeliveryPage),
  },
  {
    path: 'texts',
    label: 'Texts and emails',
    owners: true,
    load: () => import('../texts/texts-page').then((m) => m.TextsPage),
  },
  {
    path: 'sellers',
    label: 'Sellers',
    owners: true,
    load: () => import('../sellers/sellers-page').then((m) => m.SellersPage),
  },
  { path: 'staff', label: 'Staff', owners: true, load: () => import('../staff/staff-page').then((m) => m.StaffPage) },
  { path: 'log', label: 'Log', owners: true, load: () => import('../log/log-page').then((m) => m.LogPage) },
  {
    path: 'problems',
    label: 'Problems',
    owners: true,
    load: () => import('../problems/problems-page').then((m) => m.ProblemsPage),
  },
];
