import type { SendingState } from 'ui';

import { channelState, recipient, REGISTRATION_NAMES } from './words';

const SENDING: SendingState = {
  testInbox: false,
  sms: true,
  email: true,
  onlyTo: [],
  waiting: 0,
  sent: 0,
  given: 0,
  troubles: [],
};

describe('the words of the texts', () => {
  it('says how texts and emails leave, or why they wait', () => {
    expect(channelState(SENDING, 'sms')).toBe('They go out through the SMS service');
    expect(channelState(SENDING, 'email')).toBe('They go out through the email service');
    expect(channelState({ ...SENDING, sms: false }, 'sms')).toBe(
      'They wait: no SMS service is set up on the server yet',
    );
    expect(
      channelState(
        { ...SENDING, email: false, emailProblem: 'SHOP_MAIL_FROM is not an email address.' },
        'email',
      ),
    ).toBe(
      'They wait: the settings of the email service on the server are not right. SHOP_MAIL_FROM is not an email address.',
    );
    // the email service is not touched by a problem of the SMS service
    expect(
      channelState(
        { ...SENDING, sms: false, smsProblem: 'SHOP_SMS_OK is not a regular expression.' },
        'email',
      ),
    ).toBe('They go out through the email service');
    expect(channelState({ ...SENDING, testInbox: true }, 'sms')).toBe(
      'None leave: each only shows in the test inbox',
    );
  });

  it('shows a mobile number in groups, and an email address as it is', () => {
    expect(recipient('+919800000001')).toBe('+91 98000 00001');
    expect(recipient('name@example.com')).toBe('name@example.com');
    expect(recipient('+9198000')).toBe('+9198000');
  });

  it('names every state of a text', () => {
    expect(Object.keys(REGISTRATION_NAMES).sort()).toEqual([
      'CHANGED',
      'NOT_REGISTERED',
      'REGISTERED',
    ]);
  });
});
