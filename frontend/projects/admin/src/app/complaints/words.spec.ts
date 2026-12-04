import type { SentText } from 'ui';

import { deadline, sentBy, sentCount, sentState, textName } from './words';

describe('the words of complaints', () => {
  it('says which deadline is next, in Indian time', () => {
    // 4 December 2026, 15:00 in India
    expect(deadline({ state: 'NEW', due: '2026-12-04T09:30:00Z' })).toMatch(/^Answer by 4 Dec 2026, 3:00\spm$/);
    expect(deadline({ state: 'ANSWERED', due: '2026-12-04T09:30:00Z' })).toMatch(/^Resolve by 4 Dec 2026, /);
    expect(deadline({ state: 'CLOSED' })).toBe('');
  });

  it('names what a text was for, and shows a new kind as it is', () => {
    expect(textName('sign-in')).toBe('Sign-in code');
    expect(textName('complaint')).toBe('Complaint');
    expect(textName('something-new')).toBe('something-new');
    expect(textName('email')).toBe('Email address code');
  });

  it('says how a message went, and counts texts and emails apart', () => {
    const text: SentText = {
      purpose: 'order',
      body: 'Shop: order 1 is placed.',
      at: '2026-12-04T09:30:00Z',
      state: 'SENT',
    };
    const email = { ...text, email: 'name@example.com' };
    expect(sentBy(text)).toBe('Text');
    expect(sentBy(email)).toBe('Email to name@example.com');
    expect(sentCount([])).toBe('Nothing');
    expect(sentCount([text])).toBe('1 text');
    expect(sentCount([email])).toBe('1 email');
    expect(sentCount([text, email, text])).toBe('2 texts and 1 email');
  });

  it('says where a message is on its way, and why one was not sent', () => {
    expect(sentState({ state: 'SENT' })).toBe('Sent');
    expect(sentState({ state: 'WAITING' })).toBe('Waiting to be sent');
    expect(sentState({ state: 'WAITING', trouble: 'The SMS service could not be reached.' })).toBe(
      'Waiting to be sent again. The SMS service could not be reached.',
    );
    expect(
      sentState({
        state: 'NOT_SENT',
        trouble: 'The code stopped working before it could be sent.',
      }),
    ).toBe('Not sent. The code stopped working before it could be sent.');
    expect(sentState({ state: 'NOT_SENT' })).toBe('Not sent');
    expect(sentState({ state: 'TEST_INBOX' })).toBe(
      'Only in the test inbox: a test shop sends nothing',
    );
  });
});
