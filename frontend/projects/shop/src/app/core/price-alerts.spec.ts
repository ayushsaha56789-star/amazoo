import { suggested, wholeRupees } from './price-alerts';

describe('a price alert', () => {
  it('starts from about a tenth less, in whole tens from ₹100 up', () => {
    expect(suggested('649.00')).toBe('580');
    expect(suggested('1599.00')).toBe('1430');
    expect(suggested('112.00')).toBe('100');
    expect(suggested('111.00')).toBe('99');
    expect(suggested('49.50')).toBe('45');
    expect(suggested('2.00')).toBe('1');
  });

  it('starts from nothing when there is no lower price in whole rupees', () => {
    expect(suggested('1.00')).toBe('');
    expect(suggested('0.50')).toBe('');
  });

  it('reads a price in whole rupees as people type it', () => {
    expect(wholeRupees('499')).toBe('499');
    expect(wholeRupees(' 1,499 ')).toBe('1499');
    expect(wholeRupees('1,00,000')).toBe('100000');
    expect(wholeRupees('₹ 499')).toBe('499');
    expect(wholeRupees('499.00')).toBe('499');
    expect(wholeRupees('१४९९')).toBe('1499');
    expect(wholeRupees('0499')).toBe('499');
  });

  it('reads nothing that is not a price in whole rupees', () => {
    expect(wholeRupees('')).toBe('');
    expect(wholeRupees('0')).toBe('');
    expect(wholeRupees('499.50')).toBe('');
    expect(wholeRupees('-499')).toBe('');
    expect(wholeRupees('4e2')).toBe('');
    expect(wholeRupees('five hundred')).toBe('');
    expect(wholeRupees('12345678')).toBe('');
  });
});
