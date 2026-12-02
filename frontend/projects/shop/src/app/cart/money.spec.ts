import { paise, text } from './money';

describe('amounts in paise', () => {
  it('reads the amounts the server writes', () => {
    expect(paise('249.00')).toBe(24900);
    expect(paise('0.50')).toBe(50);
    expect(paise('49')).toBe(4900);
    expect(paise('1299.5')).toBe(129950);
  });

  it('writes them back the same way', () => {
    expect(text(24900)).toBe('249.00');
    expect(text(5)).toBe('0.05');
    expect(text(paise('4792.00') - paise('4543.10'))).toBe('248.90');
  });
});
