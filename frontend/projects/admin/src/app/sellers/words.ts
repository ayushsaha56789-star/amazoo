import type { SellerFile, SellerRow } from 'ui';

export type Status = SellerRow['status'];

/** The filters of the list, the applications that wait first. */
export const FILTERS: readonly { status: Status | null; label: string }[] = [
  { status: 'WAITING', label: 'Waiting' },
  { status: 'APPROVED', label: 'Approved' },
  { status: 'REFUSED', label: 'Refused' },
  { status: 'STOPPED', label: 'Stopped' },
  { status: null, label: 'All' },
];

export const STATUS_NAMES: Readonly<Record<Status, string>> = {
  WAITING: 'Waiting',
  APPROVED: 'Approved',
  REFUSED: 'Refused',
  STOPPED: 'Stopped',
};

/** How far the seller's account on this website is, for an approved or stopped seller; nothing before. */
export function loginSaid(file: SellerFile, when: (iso: string) => string): string {
  const login = file.login;
  if (!login) return '';
  if (!login.active) return 'The account is switched off.';
  if (login.waiting) {
    return login.link
      ? 'The seller has not set up the account yet. The link works for 3 days.'
      : 'The seller has not set up the account, and the link ran out. Make a new one.';
  }
  return login.lastIn ? `Last signed in ${when(login.lastIn)}.` : 'The seller has not signed in yet.';
}
