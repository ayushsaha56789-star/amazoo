import type { Routes } from '@angular/router';

import { ProductPage } from './product-page';
import { ProductsPage } from './products-page';

/** The list of products, a new product, and one product with all its parts. */
export const PRODUCTS: Routes = [
  { path: '', component: ProductsPage },
  { path: 'new', title: 'New product · Admin', component: ProductPage },
  { path: ':id', component: ProductPage },
];
