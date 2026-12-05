import type { StaffReview } from 'ui';

/** Where a review is, in a word or two. */
export const STATE_NAMES: Readonly<Record<StaffReview['state'], string>> = {
  WAITING: 'Waiting',
  SHOWN: 'Shown',
  HIDDEN: 'Not shown',
};
