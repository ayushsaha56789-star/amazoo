import { Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Rupees, Words, Sentence } from 'ui';

import { Shop } from '../core/shop';
import { deliveryLine } from './words';
import { T, Tx } from '../words/t';

/**
 * Delivery and returns, in full: how an order comes, how it is paid and cancelled, and how things go back and the money
 * comes back. The e-commerce rules ask a shop to say all of this plainly before anybody orders; the help page answers
 * the same questions in short. The numbers are the shop's own settings, as on every other page.
 */
@Component({
  selector: 'shop-returns',
  imports: [RouterLink, Rupees, T, Sentence, Tx],
  styleUrl: './policy.css',
  template: `
    @let i = shop.info();
    <div class="in page">
      <div class="top">
        <h1 class="d" tabindex="-1">{{ 'Delivery and returns' | t }}</h1>
        <p class="m">{{ 'How your order comes to you, how you pay, and how to send things back. Last changed on {changed}.' | t: { changed: CHANGED } }}</p>
        @if (words.language() === 'hi') {
          <p class="m">{{ 'If the Hindi and the English of this page say different things, the English counts.' | t }}</p>
        }
      </div>

      <section class="panel" aria-labelledby="delivery">
        <h2 class="h" id="delivery">{{ 'Delivery' | t }}</h2>
        <ul>
          <li>
            {{ 'We deliver across India, to every PIN code our courier reaches. Each product shows the day it arrives at your PIN code before you order.' | t }}
          </li>
          @if (i) {
            <li>{{ deliveryLine(i.deliveryCharge, i.freeFrom) | tx }}</li>
          }
          <li>
            <ui-t [text]="'We text you when your order leaves us, and on the day it comes. {0} shows where it is.' | t"><ng-template><a class="lk" routerLink="/orders">{{ 'Your orders' | t }}</a></ng-template></ui-t>
          </li>
          <li>{{ 'When the courier cannot deliver it, the parcel comes back to us, and you pay nothing.' | t }}</li>
        </ul>
      </section>

      <section class="panel" aria-labelledby="paying">
        <h2 class="h" id="paying">{{ 'Paying' | t }}</h2>
        <ul>
          <li>
            @if (i?.online) {
              {{ 'Online when you order, on the page of our payment company, or in cash, to the courier, when the parcel comes.' | t }}
            } @else {
              {{ 'In cash, to the courier, when the parcel comes. Nothing is paid when you order.' | t }}
            }
            @if (i) {
              {{ 'Cash on delivery is for orders up to {cashLimit}.' | t: { cashLimit: (i.cashLimit | rupees) } }}
            }
          </li>
          <li>
            {{ 'Prices are in rupees and include all taxes. Once your order is packed, its invoice is on the page of the order, to download.' | t }}
          </li>
        </ul>
      </section>

      <section class="panel" aria-labelledby="cancelling">
        <h2 class="h" id="cancelling">{{ 'Cancelling' | t }}</h2>
        <ul>
          <li>
            <ui-t [text]="'You can cancel an order until it leaves us: open it in {0} and press Cancel order. There is nothing to pay.' | t"><ng-template><a class="lk" routerLink="/orders">{{ 'Your orders' | t }}</a></ng-template></ui-t>
          </li>
          <li>{{ 'Once it has left, you can refuse the parcel at the door, and you pay nothing.' | t }}</li>
          <li>
            {{ 'When something runs out, or a price in the shop was clearly a mistake, we may cancel an order ourselves. We text you why, and there is nothing to pay.' | t }}
          </li>
        </ul>
      </section>

      <section class="panel" aria-labelledby="back">
        <h2 class="h" id="back">{{ 'Sending things back' | t }}</h2>
        <ul>
          <li>
            {{ 'Most things can be sent back within 7 days of delivery. Some have other days: the page of each product says how many, and the days it says when you order are the days you get.' | t }}
          </li>
          <li>
            {{ 'A few things cannot be sent back, and their page says so. Even those can come back within 7 days when they arrive damaged, wrong, or different from their photos.' | t }}
          </li>
          <li>
            <ui-t [text]="'Open the order in {0} and press Send things back. If you ordered without signing in, the page first asks you to sign in with the number of the order: we text you a code, so that only you send its things back. Choose everything that goes back at once, as an order has one return. For an order paid in cash, say where your money should go: a UPI ID or a bank account. A courier collects the things from your door, and you pay nothing for that.' | t"><ng-template><a class="lk" routerLink="/orders">{{ 'Your orders' | t }}</a></ng-template></ui-t>
          </li>
          <li>{{ 'Please send them unused, with their tags, in their box.' | t }}</li>
          <li>{{ 'You can stop the return until we ask the courier to collect it.' | t }}</li>
        </ul>
      </section>

      <section class="panel" aria-labelledby="refunds">
        <h2 class="h" id="refunds">{{ 'Your money back' | t }}</h2>
        <ul>
          <li>
            {{ 'When the things are back with us and checked, we send you their price within 7 days, and text you when it is sent. For an order paid online it goes back to how you paid, and your bank shows it within 5 to 7 working days; for an order paid in cash, to the UPI ID or bank account you gave. The page of the order shows each step.' | t }}
          </li>
          <li>
            {{ 'The delivery charge comes back too when the mistake was ours: when a thing arrived damaged, wrong, or different from its photos. Otherwise it is not sent back.' | t }}
          </li>
          <li>{{ 'We use your UPI ID or bank account only to send your money, and do not keep it once it is sent.' | t }}</li>
          <li>{{ 'When things come back used, or without what came with them, we may refuse the return. We text you why.' | t }}</li>
        </ul>
      </section>

      <section class="panel" aria-labelledby="other">
        <h2 class="h" id="other">{{ 'Other sizes, and warranties' | t }}</h2>
        <ul>
          <li>{{ 'We cannot swap a size or a colour yet: please send it back, and order the one you would like.' | t }}</li>
          <li>{{ 'When a thing comes with a maker\\'s warranty, its page says so, and its papers in the box say how to use it.' | t }}</li>
        </ul>
      </section>

      <section class="panel" aria-labelledby="wrong">
        <h2 class="h" id="wrong">{{ 'When something went wrong' | t }}</h2>
        <p>
          <ui-t [text]="'Please {0}. A person answers within 48 hours, and we resolve it within one month. {1} has our phone number, our email address and our grievance officer.' | t"><ng-template><a class="lk" routerLink="/complaints/new">{{ 'make a complaint' | t }}</a></ng-template><ng-template><a class="lk" routerLink="/help">{{ 'Help and contact' | t }}</a></ng-template></ui-t>
        </p>
      </section>

      <p class="also">
        <a class="lk" routerLink="/terms">{{ 'Terms of use' | t }}</a>
        <a class="lk" routerLink="/privacy">{{ 'Privacy' | t }}</a>
      </p>
    </div>
  `,
})
export class ReturnsScreen {
  /** The day these words last changed, as the page says it. */
  protected readonly CHANGED = '4 December 2026';

  protected readonly shop = inject(Shop);
  protected readonly deliveryLine = deliveryLine;
  protected readonly words = inject(Words);
}
