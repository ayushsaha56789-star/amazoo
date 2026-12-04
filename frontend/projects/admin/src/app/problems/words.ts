import type { Problem, ProblemList } from 'ui';

import { when } from '../core/time';

/** The kinds of problems, in words for the owner. */
export const KIND_NAMES: Readonly<Record<Problem['kind'], string>> = {
  FAILURE: 'Failure',
  SLOW: 'Slow answer',
  CHECK: 'Check',
  TEST: 'Test',
  PAGE: 'Page',
};

/** How often a problem happened, and when. */
export function happened(p: Problem): string {
  return p.times === 1
    ? `Happened once, on ${when(p.lastAt)}`
    : `Happened ${p.times.toLocaleString('en-IN')} times, from ${when(p.firstAt)} to ${when(p.lastAt)}`;
}

/** When it was dealt with, or whether the owners heard of it. */
export function standing(p: Problem): string {
  if (p.doneAt) return `Dealt with on ${when(p.doneAt)}`;
  return p.toldAt ? `The owners were emailed on ${when(p.toldAt)}` : 'Not emailed yet';
}

/** What to send whoever looks after the server: the problem, where, how often, and what the server knew of it. */
export function details(p: Problem): string {
  return [`${KIND_NAMES[p.kind]}: ${p.what}`, p.place, happened(p), '', p.sample].join('\n');
}

/** What the message bar says after a test email: where it went. */
export function testSent(list: Pick<ProblemList, 'testInbox' | 'email'>): string {
  if (list.testInbox) return 'The test email is in the test mailbox on this page.';
  if (!list.email) return 'The test email waits: no email service is set up on the server.';
  return 'The test email is on its way to the owners. Please look in your mailbox.';
}
