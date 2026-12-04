import type { RegisteredText, SendingState } from 'ui';

/** Where a text stands on the DLT platform, in words for the owner. */
export const REGISTRATION_NAMES: Readonly<Record<RegisteredText['state'], string>> = {
  REGISTERED: 'Registered',
  CHANGED: 'Its words changed: please register it again',
  NOT_REGISTERED: 'Not registered yet: it is not sent',
};

/** How the texts or the emails of this shop leave: through their service, or why they wait. */
export function channelState(sending: SendingState, channel: 'sms' | 'email'): string {
  if (sending.testInbox) return 'None leave: each only shows in the test inbox';
  const sms = channel === 'sms';
  const service = sms ? 'SMS service' : 'email service';
  const problem = sms ? sending.smsProblem : sending.emailProblem;
  if (problem)
    return `They wait: the settings of the ${service} on the server are not right. ${problem}`;
  if (!(sms ? sending.sms : sending.email))
    return `They wait: no ${service} is set up on the server yet`;
  return `They go out through the ${service}`;
}

/** "+91 98000 00001" for a mobile number, and an email address as it is. */
export function recipient(to: string): string {
  const parts = /^\+91(\d{5})(\d{5})$/.exec(to);
  return parts ? `+91 ${parts[1]} ${parts[2]}` : to;
}
