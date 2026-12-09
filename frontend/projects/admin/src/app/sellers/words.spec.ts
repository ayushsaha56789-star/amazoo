import type { SellerFile, SellerLogin } from 'ui';

import { loginSaid } from './words';

const at = (iso: string): string => `at ${iso}`;
const file = (login?: SellerLogin): SellerFile => ({ login }) as SellerFile;

describe('the seller account, in words', () => {
  it('says nothing before the application is approved', () => {
    expect(loginSaid(file(undefined), at)).toBe('');
  });

  it('says whether the link still works', () => {
    expect(loginSaid(file({ active: true, waiting: true, link: true }), at)).toContain('works for 3 days');
    expect(loginSaid(file({ active: true, waiting: true, link: false }), at)).toContain('Make a new one');
  });

  it('says when the seller last signed in, and when the account is off', () => {
    expect(loginSaid(file({ active: true, waiting: false, link: false, lastIn: '2026-12-09T10:00:00Z' }), at)).toBe(
      'Last signed in at 2026-12-09T10:00:00Z.',
    );
    expect(loginSaid(file({ active: true, waiting: false, link: false }), at)).toBe('The seller has not signed in yet.');
    expect(loginSaid(file({ active: false, waiting: false, link: false }), at)).toBe('The account is switched off.');
  });
});
