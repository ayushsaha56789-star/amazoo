import { ElementRef } from '@angular/core';

import { digits, inWords, pick, sixDigits, ten } from './typed';

describe('what was typed', () => {
  it('reads the digits of every script as 0 to 9', () => {
    expect(digits('९८७')).toBe('987');
    expect(digits('٣٠')).toBe('30');
    expect(digits('98765 43210')).toBe('9876543210');
    expect(digits('no digits')).toBe('');
  });

  it('finds the ten digits of a mobile number', () => {
    expect(ten('+91 98765 43210')).toBe('9876543210');
    expect(ten('098765-43210')).toBe('9876543210');
    expect(ten('९८७६५ ४३२१०')).toBe('9876543210');
  });

  it('takes six digits with spaces and dashes, and nothing else', () => {
    expect(sixDigits('560001')).toBe('560001');
    expect(sixDigits(' 560 001 ')).toBe('560001');
    expect(sixDigits('560-001')).toBe('560001');
    expect(sixDigits('५६०००१')).toBe('560001');
    expect(sixDigits('56001')).toBe('');
    expect(sixDigits('5600012')).toBe('');
    expect(sixDigits('560001a')).toBe('');
  });

  it('says a wait in words', () => {
    expect(inWords(1)).toBe('1 second');
    expect(inWords(25)).toBe('25 seconds');
    expect(inWords(60)).toBe('1:00');
    expect(inWords(245)).toBe('4:05');
    expect(inWords(3600)).toBe('1 hour');
    expect(inWords(3601)).toBe('2 hours');
  });
});

describe('going to a box', () => {
  afterEach(() => document.body.replaceChildren());

  it('chooses what is in it, so that typing replaces it', () => {
    const input = document.createElement('input');
    input.value = 'Asha Rao';
    document.body.append(input);
    pick(input);
    expect(document.activeElement).toBe(input);
    expect([input.selectionStart, input.selectionEnd]).toEqual([0, 8]);
  });

  it('takes the box as Angular gives it, too', () => {
    const input = document.createElement('input');
    input.value = '560001';
    document.body.append(input);
    pick(new ElementRef(input));
    expect(document.activeElement).toBe(input);
    expect([input.selectionStart, input.selectionEnd]).toEqual([0, 6]);
  });

  it('goes to a list as well, and to nothing when there is no box', () => {
    const select = document.createElement('select');
    document.body.append(select);
    pick(select);
    expect(document.activeElement).toBe(select);
    expect(() => pick(null)).not.toThrow();
    expect(() => pick()).not.toThrow();
  });
});
