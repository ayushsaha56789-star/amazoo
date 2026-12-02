import { Refused } from '../core/server';
import { reordered, seconds } from '../products/shelf';
import { priceText, sizeName } from '../stock/stock-line';
import { count, listed, mistake, money, moved, readRupees, stateName } from './words';

describe('the words of the catalogue pages', () => {
  it.each([
    ['1299', 1299],
    ['1,299', 1299],
    ['₹ 49.50', 49.5],
    ['Rs. 20', 20],
    ['  ', null],
    ['', null],
    ['12.345', Number.NaN],
    ['-5', Number.NaN],
    ['ten', Number.NaN],
    ['12345678', Number.NaN],
  ])('reads "%s" as %s rupees', (typed, amount) => {
    expect(readRupees(typed)).toBe(amount);
  });

  it('writes rupees the Indian way, with paise only when there are some', () => {
    expect(money(1299)).toBe('₹1,299');
    expect(money(49.5)).toBe('₹49.50');
    expect(money(1250000)).toBe('₹12,50,000');
  });

  it('puts a price in a box as people type it', () => {
    expect(priceText(1299)).toBe('1299');
    expect(priceText(49.5)).toBe('49.50');
    expect(priceText(undefined)).toBe('');
  });

  it('names a size and colour', () => {
    expect(sizeName('Navy', 'L')).toBe('Navy, size L');
    expect(sizeName('Navy', '')).toBe('Navy');
    expect(sizeName('', 'XL')).toBe('size XL');
    expect(sizeName('', '')).toBe('One size');
  });

  it('lists things the way people say them', () => {
    expect(listed([])).toBe('');
    expect(listed(['a photo'])).toBe('a photo');
    expect(listed(['a price for each size', 'a photo'])).toBe('a price for each size and a photo');
    expect(listed(['a', 'b', 'c'])).toBe('a, b and c');
  });

  it('counts', () => {
    expect(count(1, 'product')).toBe('1 product');
    expect(count(0, 'product')).toBe('0 products');
    expect(count(125000, 'product')).toBe('1,25,000 products');
    expect(count(2, 'person', 'people')).toBe('2 people');
  });

  it('says the states of a product', () => {
    expect(['draft', 'live', 'stopped'].map(stateName)).toEqual(['Draft', 'On sale', 'Off sale']);
  });

  it('shows a mistake at its field, like the server does', () => {
    expect(mistake('file', 'Please choose a photo.')).toMatchObject({
      status: 422,
      message: 'Please choose a photo.',
      fields: { file: 'Please choose a photo.' },
    });
  });

  it('moves what the server says about a line of a list to the field that shows it', () => {
    const said = new Refused(422, 'Please check the marked fields.', {
      'facts[2]': 'A fact has at most 200 letters.',
      'facts[4]': 'A fact cannot be empty.',
      name: 'Please give the product a name.',
    });
    const to = moved(said, (field) => {
      const line = /^facts\[(\d+)]$/.exec(field);
      return line ? { field: 'facts', prefix: `Line ${Number(line[1]) + 1}: ` } : null;
    });
    expect(to).toMatchObject({
      status: 422,
      fields: { facts: 'Line 3: A fact has at most 200 letters.', name: 'Please give the product a name.' },
    });
    const other = new Error('The server cannot be reached.');
    expect(moved(other, () => null)).toBe(other);
  });

  it('moves one of a list a place up or down, and not past either end', () => {
    expect(reordered([1, 2, 3], 2, -1)).toEqual([2, 1, 3]);
    expect(reordered([1, 2, 3], 2, 1)).toEqual([1, 3, 2]);
    expect(reordered([1, 2, 3], 1, -1)).toEqual([1, 2, 3]);
    expect(reordered([1, 2, 3], 3, 1)).toEqual([1, 2, 3]);
    expect(reordered([1, 2, 3], 9, 1)).toEqual([1, 2, 3]);
  });

  it('says how long a video is', () => {
    expect(seconds(1)).toBe('1 second');
    expect(seconds(12.4)).toBe('12 seconds');
    expect(seconds(29.6)).toBe('30 seconds');
  });
});
