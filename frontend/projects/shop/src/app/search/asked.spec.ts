import { convertToParamMap } from '@angular/router';

import { address, asked, type Asked, isOn, less, LONGEST, NOTHING, narrowed, pick, say, searching, tidy } from './asked';

const of = (some: Partial<Asked>): Asked => ({ ...NOTHING, ...some });
const read = (params: Record<string, string | string[]>) => asked(convertToParamMap(params));

describe('what a person asked for', () => {
  it('is nothing at first', () => {
    expect(read({})).toEqual(NOTHING);
    expect(narrowed(NOTHING)).toBe(false);
    expect(searching(NOTHING)).toBe(false);
  });

  it('stands in the address and can be read from it again', () => {
    const all = of({
      q: 'red kurta under 900',
      with: ['size:M', 'origin:india'],
      without: ['colour:red'],
      exact: true,
      sort: 'price',
    });
    const there = Object.fromEntries(Object.entries(address(all)).map(([k, v]) => [k, Array.isArray(v) ? v : String(v)]));
    expect(read(there)).toEqual(all);
  });

  it('leaves out of the address what was not asked for', () => {
    expect(Object.values(address(NOTHING)).every((v) => v === null)).toBe(true);
  });

  it('cannot be made too long or sorted in an unknown way by the address', () => {
    expect(read({ q: ` red \n  kurta ${'a'.repeat(500)}` }).q).toHaveLength(LONGEST);
    expect(read({ q: '  red   kurta ' }).q).toBe('red kurta');
    expect(read({ sort: 'advert' }).sort).toBe('match');
    expect(read({ sort: 'toString' }).sort).toBe('match');
  });

  it('can be taken back as soon as something was said, picked or sorted', () => {
    expect(narrowed(of({ q: 'cup' }))).toBe(true);
    expect(narrowed(of({ with: ['size:M'] }))).toBe(true);
    expect(narrowed(of({ sort: 'price' }))).toBe(false);
    expect(searching(of({ sort: 'price' }))).toBe(true);
  });
});

describe('another sentence', () => {
  it('keeps what was picked and forgets what belonged to the old words', () => {
    const before = of({ q: 'stel', with: ['size:M'], without: ['material:steel'], exact: true, sort: 'price' });
    expect(say(before, 'cup')).toEqual(of({ q: 'cup', with: ['size:M'], sort: 'price' }));
  });

  it('has no spaces that do not matter', () => {
    expect(tidy('  red  kurta\t under 900 ')).toBe('red kurta under 900');
  });
});

describe('a chip', () => {
  it('that comes from a word is remembered as taken away', () => {
    expect(less(of({ q: 'red kurta' }), { key: 'colour:red', word: true }).without).toEqual(['colour:red']);
  });

  it('that was picked is simply gone', () => {
    expect(less(of({ with: ['size:M', 'size:L'] }), { key: 'size:M', word: false }).with).toEqual(['size:L']);
  });
});

describe('an option', () => {
  it('is added and taken away again', () => {
    const on = pick(NOTHING, { key: 'colour:red', on: false });
    expect(on.with).toEqual(['colour:red']);
    expect(pick(on, { key: 'colour:red', on: true })).toEqual(NOTHING);
  });

  it('that was typed can be taken away and comes back without being doubled', () => {
    const off = pick(of({ q: 'red kurta' }), { key: 'colour:red', on: true });
    expect(off).toEqual(of({ q: 'red kurta', without: ['colour:red'] }));
    expect(pick(off, { key: 'colour:red', on: false })).toEqual(of({ q: 'red kurta' }));
  });

  it('that is a price replaces the price before it', () => {
    const at500 = pick(of({ with: ['size:M'] }), { key: 'price:-500', on: false });
    expect(pick(at500, { key: 'price:-1000', on: false }).with).toEqual(['size:M', 'price:-1000']);
  });

  it('looks switched on from the tap on, before the server has answered', () => {
    const red = { key: 'colour:red', on: false };
    const before = of({ q: 'kurta' });
    expect(isOn(red, before, before)).toBe(false);
    expect(isOn(red, before, pick(before, red))).toBe(true);
  });

  it('looks switched off from the tap on', () => {
    const red = { key: 'colour:red', on: true };
    const picked = of({ with: ['colour:red'] });
    expect(isOn(red, picked, pick(picked, red))).toBe(false);
    const typed = of({ q: 'red kurta' });
    expect(isOn(red, typed, pick(typed, red))).toBe(false);
    expect(isOn({ ...red, on: false }, pick(typed, red), typed)).toBe(true);
  });

  it('that is a price goes off when another price is tapped', () => {
    const typed = of({ q: 'kurta under 1000' });
    const next = pick(typed, { key: 'price:-500', on: false });
    expect(isOn({ key: 'price:-1000', on: true }, typed, next)).toBe(false);
    expect(isOn({ key: 'price:-500', on: false }, typed, next)).toBe(true);
  });
});
