import type { Routes } from '@angular/router';

import { DispatchPage } from './dispatch-page';
import { OrdersPage } from './orders-page';

/** The orders to pack and send, and one order with its next step. */
export const ORDERS: Routes = [
  { path: '', component: OrdersPage },
  { path: ':number', component: DispatchPage },
];
