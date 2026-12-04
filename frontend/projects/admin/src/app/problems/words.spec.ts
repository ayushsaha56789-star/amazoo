import type { Problem } from 'ui';

import { when } from '../core/time';
import { details, happened, KIND_NAMES, standing, testSent } from './words';

const PROBLEM: Problem = {
  id: 7,
  kind: 'FAILURE',
  what: 'IllegalStateException, because of SQLException',
  place: 'POST /api/shop/orders',
  sample: 'IllegalStateException: Not now\n    at app.shop.orders.Orders.place:120',
  times: 1,
  firstAt: '2026-12-04T09:50:00Z',
  lastAt: '2026-12-04T09:50:00Z',
};

describe('the words of the problems', () => {
  it('says how often a problem happened, and when', () => {
    expect(happened(PROBLEM)).toBe(`Happened once, on ${when('2026-12-04T09:50:00Z')}`);
    expect(happened({ ...PROBLEM, times: 12345, lastAt: '2026-12-04T10:15:00Z' })).toBe(
      `Happened 12,345 times, from ${when('2026-12-04T09:50:00Z')} to ${when('2026-12-04T10:15:00Z')}`,
    );
  });

  it('says whether the owners heard of it, or when it was dealt with', () => {
    expect(standing(PROBLEM)).toBe('Not emailed yet');
    expect(standing({ ...PROBLEM, toldAt: '2026-12-04T09:51:00Z' })).toBe(
      `The owners were emailed on ${when('2026-12-04T09:51:00Z')}`,
    );
    expect(standing({ ...PROBLEM, toldAt: '2026-12-04T09:51:00Z', doneAt: '2026-12-04T11:00:00Z' })).toBe(
      `Dealt with on ${when('2026-12-04T11:00:00Z')}`,
    );
  });

  it('puts together what to send whoever looks after the server', () => {
    expect(details(PROBLEM)).toBe(
      [
        'Failure: IllegalStateException, because of SQLException',
        'POST /api/shop/orders',
        `Happened once, on ${when('2026-12-04T09:50:00Z')}`,
        '',
        'IllegalStateException: Not now',
        '    at app.shop.orders.Orders.place:120',
      ].join('\n'),
    );
  });

  it('says where a test email went', () => {
    expect(testSent({ testInbox: true, email: false })).toBe('The test email is in the test mailbox on this page.');
    expect(testSent({ testInbox: false, email: false })).toBe(
      'The test email waits: no email service is set up on the server.',
    );
    expect(testSent({ testInbox: false, email: true })).toBe(
      'The test email is on its way to the owners. Please look in your mailbox.',
    );
  });

  it('names every kind of problem', () => {
    expect(Object.keys(KIND_NAMES).sort()).toEqual(['CHECK', 'FAILURE', 'PAGE', 'SLOW', 'TEST']);
  });
});
