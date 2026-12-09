import type { MyReview } from 'ui';
import { w } from '../words/t';

/** Where a review is, in the words the shopper reads: shown with | tx. */
export const STATES: Readonly<Record<MyReview['state'], string>> = {
  WAITING: w('Waiting to be read'),
  SHOWN: w('Shown'),
  HIDDEN: w('Not shown'),
};
