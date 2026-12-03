import type { Routes } from '@angular/router';

import { ReturnPage } from './return-page';
import { ReturnsPage } from './returns-page';

/** The returns, one step at a time, and one return with its next step. */
export const RETURNS: Routes = [
  { path: '', component: ReturnsPage },
  { path: ':number', component: ReturnPage },
];
