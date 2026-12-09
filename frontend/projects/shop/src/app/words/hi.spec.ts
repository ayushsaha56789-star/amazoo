import { Words } from 'ui';

import { HI } from './hi';

/** The places of a sentence, such as {name}, by their names. */
const places = (text: string) => (text.match(/\{\w+\}/g) ?? []).sort();

/** The sentence of the shop that holds these words: for the long ones of the privacy page. */
function holding(words: string): string {
  const found = Object.keys(HI).filter((english) => english.includes(words));
  expect(found, words).toHaveLength(1);
  return HI[found[0] as keyof typeof HI];
}

function hindi(): Words {
  const words = new Words();
  words.use('hi', HI);
  return words;
}

describe('the Hindi of the shop', () => {
  it('has words for every sentence, with the places of its English', () => {
    for (const [english, words] of Object.entries(HI)) {
      expect(words.trim(), english).not.toBe('');
      expect(places(words), english).toEqual(places(english));
    }
  });

  it('is written in Hindi, but for an example address and the names of codes', () => {
    const asTheyAre = Object.entries(HI)
      .filter(([, words]) => !/[\u0900-\u097F]/.test(words))
      .map(([english]) => english);
    expect(asTheyAre.sort()).toEqual(['GSTIN', 'UPI ID', 'name@example.com']);
  });

  it('names the buttons on the privacy page as the shop shows them', () => {
    expect(HI['"Often bought with this"']).toBe(`"${HI['Often bought with this']}"`);
    expect(HI['"Goes well with this"']).toBe(`"${HI['Goes well with this']}"`);
    expect(HI['"Tell me when the price comes down"']).toBe(
      `"${HI['Tell me when the price comes down']}"`,
    );
    expect(holding('and "tell me when it is back"')).toContain(
      `"${HI['Tell me when it is back']}"`,
    );
  });

  it('says where money went back by the last digits of the account, as the privacy page does', () => {
    expect(holding('a hidden form such as "ending 1234"')).toContain('"आखिरी अंक 1234"');
    expect(HI['the bank account ending {digits}']).toContain('आखिरी अंक {digits}');
    // as the server writes it, after "to your" on the page of a return
    const words = hindi();
    const sentTo = words.tx('bank account ending 1234');
    expect(sentTo).toBe('आखिरी अंक 1234 वाले बैंक खाते');
    expect(words.t('to your {sentTo}', { sentTo })).toBe('आखिरी अंक 1234 वाले बैंक खाते पर');
  });

  it('reads the two halves around the amount in the cart as one sentence', () => {
    // the cart says: Add <b>₹120</b> more for free delivery.
    expect(`${HI['Add']} ₹120 ${HI['more for free delivery.']}`).toBe(
      'फ़्री डिलीवरी के लिए ₹120 का और सामान डालें।',
    );
  });
});
