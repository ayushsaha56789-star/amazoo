import { about, dayAndTime, dayOf } from './words';

describe('the words of a complaint', () => {
  it('says what it is about in a few words', () => {
    expect(about('DELIVERY')).toBe('About delivery');
    expect(about('PRODUCT')).toBe('About a product');
    expect(about('OTHER')).toBe('About something else');
  });

  it('says the day and the time in India, wherever the browser is', () => {
    // 4 December 2026, 15:00 in India
    expect(dayAndTime('2026-12-04T09:30:00Z').replace(/\s/g, ' ')).toBe('Friday, 4 December, 3:00 pm');
    // 00:30 in India on the 5th is still the 4th in London
    expect(dayOf('2026-12-04T19:00:00Z')).toBe('Saturday, 5 December');
  });
});
