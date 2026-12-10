import type { Routes } from '@angular/router';

import { PayoutsPage } from './payouts-page';
import { StatementPage } from './statement-page';

/** What the shop pays other sellers, and the statement of one payout. */
export const PAYOUTS: Routes = [
  { path: '', component: PayoutsPage },
  { path: ':id', component: StatementPage },
];
