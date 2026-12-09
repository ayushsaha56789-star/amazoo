import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';

import { SORTS } from '../search/asked';
import { injectWords, T, w } from '../words/t';

/**
 * How the shop sorts what a search finds, and the rows without a search: the main parameters, the most important
 * first, as the e-commerce rules ask, in words a shopper reads in a minute. It says what the server does
 * (search/Search.java, Round.java and Shelf.java, storefront/Picking.java, picks/GoesWith.java and Together.java,
 * home/deals.ts): a change there changes this page too, and its date. docs/marketplace.md lists the duty and the other
 * duties of the shop.
 */
@Component({
  selector: 'shop-sorting',
  imports: [RouterLink, T],
  styleUrl: './policy.css',
  template: `
    <div class="in page">
      <div class="top">
        <h1 class="d" tabindex="-1">{{ 'How we sort search results' | t }}</h1>
        <p class="m">{{ 'What decides the order of the things you find, from the most important to the least. Last changed on {changed}.' | t: { changed: CHANGED } }}</p>
        @if (words.language() === 'hi') {
          <p class="m">{{ 'If the Hindi and the English of this page say different things, the English counts.' | t }}</p>
        }
      </div>

      <section class="panel" aria-labelledby="paid">
        <h2 class="h" id="paid">{{ 'Nobody pays to be first' | t }}</h2>
        <p>{{ 'Nobody can pay us to show a product first, or higher up, and there are no adverts between the results.' | t }}</p>
      </section>

      <section class="panel" aria-labelledby="match">
        <h2 class="h" id="match">{{ SORTS.match | t }}</h2>
        <p>{{ 'Unless you choose another order, a search shows its results in this one. Each rule only decides between things that are equal in every rule above it.' | t }}</p>
        <ol>
          <li>{{ 'What you can buy now comes first. Sold-out things come last, in every order.' | t }}</li>
          <li>{{ 'Then what has more of what you asked for. This only counts when nothing has all of it, and we show what comes closest.' | t }}</li>
          <li>
            {{ 'Then, if you asked for a low price with a word such as “cheap”, “budget” or “sasta”, the lowest price at your door comes first. If you asked for speed with a word such as “fast”, “tomorrow” or “jaldi”, what we can send soonest comes first.' | t }}
          </li>
          <li>
            {{ 'Then how clearly the product says your words. A word in its name counts most. Next come the search words our staff gave it, then what it is for, who it is for, the occasion, what it is made of and its department. A word in its description counts least.' | t }}
          </li>
          <li>{{ 'Last, when two things are still equal: the one that came to the shop first.' | t }}</li>
        </ol>
        <p>
          {{ 'When the page shows what comes closest to what your whole search means, the fourth rule is a different one: what comes closer to that meaning comes first.' | t }}
        </p>
      </section>

      <section class="panel" aria-labelledby="other">
        <h2 class="h" id="other">{{ 'Other orders' | t }}</h2>
        <p>
          {{ 'In “{panel}” you can choose another order. Sold-out things still come last, and of two equal things, the one that came to the shop first comes first.' | t: { panel: words.t('Filter and sort') } }}
        </p>
        <dl class="ways">
          @for (o of others; track o.name) {
            <div>
              <dt>{{ o.name | t }}</dt>
              <dd>{{ o.how | t }}</dd>
            </div>
          }
        </dl>
      </section>

      <section class="panel" aria-labelledby="typed">
        <h2 class="h" id="typed">{{ 'What you typed' | t }}</h2>
        <ul>
          <li>
            {{ 'When a word looks misspelt, we search for the word we think you meant, and say so. “{keep}” searches for your words as you typed them.' | t: { keep: words.t('Keep my spelling') } }}
          </li>
          <li>{{ 'Words we do not understand are left out, and the page says which.' | t }}</li>
          <li>
            {{ 'When nothing has everything you asked for, we show what comes closest: what has the most of it, or one thing less, and the page says so. A price you named, and who it is for, are never given up.' | t }}
          </li>
          <li>
            {{ 'When your words find nothing, or some of them have to be left out, we also read what your whole search means, in Hindi or Hinglish too. If other things come closer to it, we show those, and the page says so.' | t }}
          </li>
        </ul>
      </section>

      <section class="panel" aria-labelledby="browse">
        <h2 class="h" id="browse">{{ 'Without a search' | t }}</h2>
        <ul>
          <li>{{ 'The front page and each department show their things in the order they came to the shop, with sold-out things last.' | t }}</li>
          <li>
            {{ 'The tiles at the top of the front page take up to three things each from the start of that list: things that fit the tile, have a picture and are not sold out, and where possible are not on another tile already.' | t }}
          </li>
          <li>
            {{ 'The row “{videos}” shows the things that have a video, in the order they came to the shop.' | t: { videos: words.t('See it move before you buy') } }}
          </li>
        </ul>
      </section>

      <section class="panel" aria-labelledby="picks">
        <h2 class="h" id="picks">{{ 'Next to a product and your cart' | t }}</h2>
        <ul>
          <li>
            {{ 'First, “{goes}” shows the things our team chose to go with that product, in the order the team put them. Nobody pays for a place in it. Next to your cart, “{goesCart}” shows what the team chose for the newest thing in it first, then for the one before it, and so on.' | t: { goes: words.t('Goes well with this'), goesCart: words.t('Goes well with what is in your cart') } }}
          </li>
          <li>
            {{ 'Next to a product, “{often}” shows what at least 3 different people bought in one order with it in the last year: what the most people bought comes first. Next to your cart, “{cart}” does the same for what is in it.' | t: { often: words.t('Often bought with this'), cart: words.t('Often bought with what is in your cart') } }}
          </li>
          <li>
            {{ 'Last, a row shows more things from the same department, in the order they came to the shop: for your cart, the department of the newest thing in it.' | t }}
          </li>
          <li>{{ 'These rows show only what you can buy now, nothing that is already on the page or in your cart, and each thing in one row only.' | t }}</li>
        </ul>
      </section>

      <section class="panel" aria-labelledby="never">
        <h2 class="h" id="never">{{ 'What does not change the order' | t }}</h2>
        <ul>
          <li>{{ 'Who you are, what you looked at or bought before, and your PIN code: for the same search, everybody gets the same order.' | t }}</li>
          <li>{{ 'Reviews and stars.' | t }}</li>
          <li>{{ 'How much we earn on a thing.' | t }}</li>
        </ul>
        <p>{{ 'When the way we sort changes, this page changes with it, and the date at the top says when.' | t }}</p>
      </section>

      <p class="also">
        <a class="lk" routerLink="/terms">{{ 'Terms of use' | t }}</a>
        <a class="lk" routerLink="/privacy">{{ 'Privacy' | t }}</a>
        <a class="lk" routerLink="/help">{{ 'Help and contact' | t }}</a>
      </p>
    </div>
  `,
})
export class SortingScreen {
  /** The day these words last changed, as the page says it. */
  protected readonly CHANGED = '10 December 2026';

  protected readonly SORTS = SORTS;

  /** The orders a shopper can choose besides the best match, by the names the panel gives them. */
  protected readonly others = [
    { name: SORTS.price, how: w('The price at your door, with tax and delivery, lowest first.') },
    {
      name: SORTS.fast,
      how: w(
        'What we can send soonest comes first. The day it reaches you also depends on your PIN code, but the order is the same for every PIN code.',
      ),
    },
    { name: SORTS.origin, how: w('By the country it was made in, A to Z by its name in English.') },
  ];

  /** The shop's words, which know its sentences: a name used here that the shop does not have does not build. */
  protected readonly words = injectWords();
}
