import { isZero, rupees } from './rupees';

describe('rupees', () => {
  it('groups the Indian way and leaves out empty paise', () => {
    expect(rupees('0.00')).toBe('₹0');
    expect(rupees('49.00')).toBe('₹49');
    expect(rupees('1299.00')).toBe('₹1,299');
    expect(rupees('123456.50')).toBe('₹1,23,456.50');
    expect(rupees('12345678.05')).toBe('₹1,23,45,678.05');
  });

  it('keeps very large amounts exact', () => {
    expect(rupees('9007199254740993.10')).toBe('₹9,00,71,99,25,47,40,993.10');
  });

  it('knows when there is nothing to pay', () => {
    expect(isZero('0.00')).toBe(true);
    expect(isZero('0.50')).toBe(false);
  });
});
