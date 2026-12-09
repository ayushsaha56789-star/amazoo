import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { fill, Sentence, Words } from './words';

/** A few sentences, as the shop's Hindi words have them. */
const HI = {
  Cart: 'कार्ट',
  'Arrives {0}': '{0} को आएगा',
  'Photo by {name}': '{name} की फ़ोटो',
  'Size {size}': 'साइज़ {size}',
  '{percent}% off': '{percent}% छूट',
  '₹{amount} off': '₹{amount} की छूट',
  'up to ₹{most}': '₹{most} तक',
  'until {day}': '{day} तक',
  'when your things come to ₹{min} or more': 'जब आपका सामान ₹{min} या उससे ज़्यादा का हो',
  '1 second': '1 सेकंड',
  '{seconds} seconds': '{seconds} सेकंड',
  '1 minute': '1 मिनट',
  '{minutes} minutes': '{minutes} मिनट',
  'This address got 3 codes today. You can ask for another in {again}, or use another address.':
    'इस पते पर आज 3 कोड भेजे जा चुके हैं। आप {again} बाद दूसरा कोड माँग सकते हैं, या कोई दूसरा पता इस्तेमाल करें।',
  'Please choose a size.': 'कृपया साइज़ चुनें।',
  // a sentence of places only would take any text, so it is never looked for
  '{0}': 'कुछ भी',
  // and one without words is no sentence yet
  'Not yet': '',
};

function hindi(): Words {
  const words = new Words();
  words.use('hi', HI);
  return words;
}

describe('the words of the shop', () => {
  it('puts the values into the places of a sentence', () => {
    expect(fill('Arrives {0}', { 0: 'Monday' })).toBe('Arrives Monday');
    expect(fill('Open it in {0} and press {1}.', { 1: 'Cancel' })).toBe(
      'Open it in {0} and press Cancel.',
    );
    expect(fill('{n} things', { n: null })).toBe(' things');
    expect(fill('Cart')).toBe('Cart');
  });

  it('speaks English as the sentences are written', () => {
    const words = new Words();
    expect(words.language()).toBe('en');
    expect(words.t('Arrives {0}', { 0: 'Thursday, 10 December' })).toBe(
      'Arrives Thursday, 10 December',
    );
    expect(words.tx('10% off, up to ₹200')).toBe('10% off, up to ₹200');
    words.use('en', HI);
    expect(words.t('Cart')).toBe('Cart');
  });

  it('speaks Hindi, with the dates in its values', () => {
    const words = hindi();
    expect(words.language()).toBe('hi');
    expect(words.t('Cart')).toBe('कार्ट');
    expect(words.t('Arrives {0}', { 0: 'Thursday, 10 December' })).toBe('गुरुवार, 10 दिसंबर को आएगा');
    expect(words.t('Photo by {name}', { name: 'Asha' })).toBe('Asha की फ़ोटो');
  });

  it('shows the English of a sentence without Hindi, never its key or a blank', () => {
    const words = hindi();
    expect(words.t('Not yet')).toBe('Not yet');
    expect(words.t('Something new {n}', { n: 3 })).toBe('Something new 3');
    expect(words.tx('A sentence the server wrote today.')).toBe(
      'A sentence the server wrote today.',
    );
    expect(words.tx('')).toBe('');
  });

  it('knows a sentence of the server, also with other values in its places', () => {
    const words = hindi();
    expect(words.tx('Please choose a size.')).toBe('कृपया साइज़ चुनें।');
    expect(words.tx('₹200 off')).toBe('₹200 की छूट');
    expect(words.tx('10% off')).toBe('10% छूट');
    expect(words.tx('Photo by Ravi Kumar')).toBe('Ravi Kumar की फ़ोटो');
  });

  it('says a number with its word inside a sentence, but leaves a name as it is', () => {
    const words = hindi();
    const asked =
      'This address got 3 codes today. You can ask for another in {again}, or use another address.';
    expect(words.tx(fill(asked, { again: '25 seconds' }))).toBe(
      'इस पते पर आज 3 कोड भेजे जा चुके हैं। आप 25 सेकंड बाद दूसरा कोड माँग सकते हैं, या कोई दूसरा पता इस्तेमाल करें।',
    );
    expect(words.tx(fill(asked, { again: '1 minute' }))).toContain('आप 1 मिनट बाद');
    expect(words.tx(fill(asked, { again: '12 minutes' }))).toContain('आप 12 मिनट बाद');
    // a name has words in the place, so it is no number with its word
    expect(words.tx('Photo by Size 10 Store')).toBe('Size 10 Store की फ़ोटो');
    expect(words.tx('Photo by Size M')).toBe('Size M की फ़ोटो');
  });

  it('says a list of parts it knows, such as the rules of a coupon, part by part', () => {
    const words = hindi();
    expect(words.tx('10% off, up to ₹200, until 31 December')).toBe('10% छूट, ₹200 तक, 31 दिसंबर तक');
    expect(words.tx('₹50 off, until 2 January 2027')).toBe('₹50 की छूट, 2 जनवरी 2027 तक');
    expect(words.tx('₹150 off, when your things come to ₹999 or more')).toBe(
      '₹150 की छूट, जब आपका सामान ₹999 या उससे ज़्यादा का हो',
    );
    // with one part it does not know, only the dates of the list change
    expect(words.tx('Red, Blue, 10 December')).toBe('Red, Blue, 10 दिसंबर');
  });

  it('changes a day or a month only in a date', () => {
    const words = hindi();
    expect(words.tx('Sunday, 13 December')).toBe('रविवार, 13 दिसंबर');
    expect(words.tx('By 2 May')).toBe('By 2 मई');
    expect(words.tx('May Sunday come')).toBe('May Sunday come');
    expect(words.tx('Sunday Morning Tea')).toBe('Sunday Morning Tea');
  });

  it('never takes a sentence of places only, which would fit any text', () => {
    const words = hindi();
    expect(words.tx('Ravi')).toBe('Ravi');
    expect(words.tx('25 seconds, Ravi')).toBe('25 seconds, Ravi');
  });

  it('says each sentence of a record, such as the problems at the fields of a form', () => {
    const words = hindi();
    expect(words.txEach({ size: 'Please choose a size.', name: 'Type your name.' })).toEqual({
      size: 'कृपया साइज़ चुनें।',
      name: 'Type your name.',
    });
  });

  it('goes back to English', () => {
    const words = hindi();
    words.use('en');
    expect(words.language()).toBe('en');
    expect(words.t('Cart')).toBe('Cart');
    expect(words.tx('₹200 off')).toBe('₹200 off');
  });
});

/** Sentences with parts of their own: bold words, and a link that Hindi puts in another place. */
@Component({
  imports: [Sentence],
  template: `
    <p id="number">
      <ui-t [text]="'Order number {0}'"
        ><ng-template><b>540-275-275</b></ng-template></ui-t
      >
    </p>
    <p id="comma">
      <ui-t [text]="'The order goes with {0}, the number you signed in with.'"
        ><ng-template><b>+91 98765 43210</b></ng-template></ui-t
      >
    </p>
    <p id="order">
      <ui-t [text]="'{1} दबाने से पहले {0} खोलें।'"
        ><ng-template><a href="/orders">ऑर्डर</a></ng-template
        ><ng-template><b>Cancel</b></ng-template></ui-t
      >
    </p>
  `,
})
class Parts {}

describe('a sentence with parts of its own', () => {
  it('puts every part in its place, without a space of its own before or after the words', async () => {
    const frame = TestBed.createComponent(Parts);
    await frame.whenStable();
    const text = (id: string) =>
      (frame.nativeElement as HTMLElement).querySelector(`#${id}`)?.textContent;
    expect(text('number')).toBe('Order number 540-275-275');
    expect(text('comma')).toBe(
      'The order goes with +91 98765 43210, the number you signed in with.',
    );
    expect(text('order')).toBe('Cancel दबाने से पहले ऑर्डर खोलें।');
  });
});
