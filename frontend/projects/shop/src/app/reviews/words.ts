import type { MyReview } from 'ui';

/** Where a review is, in the words the shopper reads. */
export const STATES: Readonly<Record<MyReview['state'], string>> = {
  WAITING: 'Waiting to be read',
  SHOWN: 'Shown',
  HIDDEN: 'Not shown',
};
