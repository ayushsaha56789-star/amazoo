import { deadline, textName } from './words';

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
  });
});
