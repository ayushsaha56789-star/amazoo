import type { Routes } from '@angular/router';

import { ComplaintPage } from './complaint-page';
import { ComplaintsPage } from './complaints-page';

/** The complaints, the nearest deadline first, and one complaint with its answer. */
export const COMPLAINTS: Routes = [
  { path: '', component: ComplaintsPage },
  { path: ':number', component: ComplaintPage },
];
