import { backTo } from './guards';

describe('where to go after signing in', () => {
  it.each([
    ['/log', '/log'],
    ['/staff?open=1', '/staff?open=1'],
    ['//elsewhere.example', '/'],
    ['/\\elsewhere.example', '/'],
    ['https://elsewhere.example/', '/'],
    ['javascript:alert(1)', '/'],
    ['/sign-in', '/'],
    ['/invitation#token', '/'],
    ['', '/'],
    [undefined, '/'],
  ])('%s leads to %s', (wanted, to) => {
    expect(backTo(wanted)).toBe(to);
  });
});
