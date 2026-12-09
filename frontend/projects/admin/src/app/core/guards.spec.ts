import { backTo, sellerMayOpen } from './guards';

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

describe('where a seller may go', () => {
  it.each([
    ['/seller', true],
    ['/seller/products', true],
    ['/seller/products/12', true],
    ['/seller/stock?q=pot', true],
    ['/seller/orders?page=2', true],
    ['/account', true],
    ['/account?step=phone', true],
    ['/', false],
    ['/sellers', false],
    ['/sellers/1', false],
    ['/orders', false],
    ['/accounts', false],
    ['/log?subject=seller', false],
  ])('%s: %s', (url, may) => {
    expect(sellerMayOpen(url)).toBe(may);
  });
});
