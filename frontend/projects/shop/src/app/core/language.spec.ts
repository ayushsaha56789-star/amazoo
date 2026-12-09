import { languageOf } from './language';

describe('the language a person chose', () => {
  it('is Hindi only for a cookie that says exactly that', () => {
    expect(languageOf('lang=hi')).toBe('hi');
    expect(languageOf('theme=dark; lang=hi')).toBe('hi');
    expect(languageOf('lang=hi; pin=411001')).toBe('hi');
    expect(languageOf('a=1;lang=hi;b=2')).toBe('hi');
  });

  it('is English for anything else', () => {
    expect(languageOf(null)).toBe('en');
    expect(languageOf(undefined)).toBe('en');
    expect(languageOf('')).toBe('en');
    expect(languageOf('lang=en')).toBe('en');
    expect(languageOf('lang=HI')).toBe('en');
    expect(languageOf('lang=hindi')).toBe('en');
    expect(languageOf('lang=hi-IN')).toBe('en');
    expect(languageOf('lang=hi%3Bx')).toBe('en');
    expect(languageOf('slang=hi')).toBe('en');
    expect(languageOf('lang= hi')).toBe('en');
    expect(languageOf('lang=../hi')).toBe('en');
  });
});
