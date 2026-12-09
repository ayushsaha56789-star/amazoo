import { Component, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { type Help, Rupees, Words, Sentence } from 'ui';

import { Shop } from '../core/shop';
import { T } from '../words/t';

/**
 * The terms of use: who sells, what an order is, and what each side may expect. Who sells, and where, is what the
 * owner wrote in the admin, as on the help page; the numbers are the shop's own settings. Nothing here takes away a
 * shopper's rights under the law: the page says so.
 */
@Component({
  selector: 'shop-terms',
  imports: [RouterLink, Rupees, T, Sentence],
  styleUrl: './policy.css',
  template: `
    @let h = help();
    @let i = shop.info();
    <div class="in page">
      <div class="top">
        <h1 class="d" tabindex="-1">{{ 'Terms of use' | t }}</h1>
        <p class="m">{{ 'The rules for shopping here. Placing an order means you agree to them. Last changed on {changed}.' | t: { changed: CHANGED } }}</p>
        @if (words.language() === 'hi') {
          <p class="m">{{ 'If the Hindi and the English of this page say different things, the English counts.' | t }}</p>
        }
      </div>

      <section class="panel" aria-labelledby="who">
        <h2 class="h" id="who">{{ 'Who sells' | t }}</h2>
        <p>{{ '{seller} sells everything in this shop, and sends it to you.' | t: { seller: h.seller } }}</p>
        @if (h.address || h.gstin) {
          <dl class="ways">
            @if (h.address) {
              <div>
                <dt>{{ 'Address' | t }}</dt>
                <dd class="lines">{{ h.address }}</dd>
              </div>
            }
            @if (h.gstin) {
              <div>
                <dt>{{ 'GSTIN' | t }}</dt>
                <dd>{{ h.gstin }}</dd>
              </div>
            }
          </dl>
        }
        <p><ui-t [text]="'{0} says how to reach us.' | t"><ng-template><a class="lk" routerLink="/help">{{ 'Help and contact' | t }}</a></ng-template></ui-t></p>
      </section>

      <section class="panel" aria-labelledby="account">
        <h2 class="h" id="account">{{ 'Your account' | t }}</h2>
        <ul>
          <li>
            <ui-t [text]="'You sign in with your mobile number and a code we text to it. Anybody who has your phone can sign in: please keep it locked. If you lose it, sign out everywhere from {0} on another device.' | t"><ng-template><a class="lk" routerLink="/account">{{ 'Your account' | t }}</a></ng-template></ui-t>
          </li>
          <li>{{ 'Please give a mobile number and an address that are yours, or of the person you order for, who agreed.' | t }}</li>
          <li>{{ 'You need to be 18 or over to order. A parent or guardian can order for a child, with their own number.' | t }}</li>
        </ul>
      </section>

      <section class="panel" aria-labelledby="orders">
        <h2 class="h" id="orders">{{ 'Prices and orders' | t }}</h2>
        <ul>
          <li>
            {{ 'Prices are in rupees and include all taxes. Before you order, the page of each product and the checkout show the price, what delivery costs, and the day it arrives.' | t }}
          </li>
          <li>
            {{ 'Your order is placed when you confirm it, and we text you its number.' | t }}
            @if (i) {
              {{ 'An order may have up to {mostOfOne} of one thing.' | t: { mostOfOne: i.mostOfOne } }}
            }
          </li>
          <li>
            {{ 'When something runs out, or a price in the shop was clearly a mistake, we may cancel the order. We text you why, and there is nothing to pay.' | t }}
          </li>
          <li>
            @if (i?.online) {
              {{ 'You pay online when you order, on the page of our payment company, or in cash when the parcel comes.' | t }}
            } @else {
              {{ 'You pay in cash when the parcel comes.' | t }}
            }
            @if (i) {
              {{ 'Cash on delivery is for orders up to {cashLimit}.' | t: { cashLimit: (i.cashLimit | rupees) } }}
            }
          </li>
          <li>
            <ui-t [text]="'How delivery, cancelling, returns and refunds work is in {0}.' | t"><ng-template><a class="lk" routerLink="/returns">{{ 'Delivery and returns' | t }}</a></ng-template></ui-t>
          </li>
        </ul>
      </section>

      <section class="panel" aria-labelledby="fair">
        <h2 class="h" id="fair">{{ 'Using the shop fairly' | t }}</h2>
        <p>
          {{ 'Please do not order things you do not mean to take, order to resell them in bulk, use a number that is not yours without its owner\\'s yes, or try to harm the shop or the people who use it, such as with programs that copy it or break into it. We may cancel orders placed that way.' | t }}
        </p>
      </section>

      <section class="panel" aria-labelledby="rights">
        <h2 class="h" id="rights">{{ 'Your rights' | t }}</h2>
        <ul>
          <li>{{ 'We answer for the things we sell, as the law of India says. Nothing here takes away your rights under the Consumer Protection Act, 2019.' | t }}</li>
          <li>
            <ui-t [text]="'When something went wrong, please {0}. A person answers within 48 hours, and we resolve it within one month. Our grievance officer sees to every one.' | t"><ng-template><a class="lk" routerLink="/complaints/new">{{ 'make a complaint' | t }}</a></ng-template></ui-t>
          </li>
          <li>
            {{ 'You can also call the National Consumer Helpline on 1915, or go to a consumer commission, also the one where you live.' | t }}
          </li>
        </ul>
      </section>

      <section class="panel" aria-labelledby="law">
        <h2 class="h" id="law">{{ 'The law, and changes' | t }}</h2>
        <ul>
          <li>{{ 'These terms are under the law of India.' | t }}</li>
          <li>
            {{ 'When we change them, the new ones say from which day, here. An order keeps the terms of the day it was placed.' | t }}
          </li>
          <li><ui-t [text]="'What we keep about you, and why, is in {0}.' | t"><ng-template><a class="lk" routerLink="/privacy">{{ 'Privacy' | t }}</a></ng-template></ui-t></li>
        </ul>
      </section>

      <p class="also">
        <a class="lk" routerLink="/returns">{{ 'Delivery and returns' | t }}</a>
        <a class="lk" routerLink="/privacy">{{ 'Privacy' | t }}</a>
        <a class="lk" routerLink="/help">{{ 'Help and contact' | t }}</a>
      </p>
    </div>
  `,
})
export class TermsScreen {
  /** Who sells, and how to reach a person, as the owner wrote them. */
  readonly help = input.required<Help>();

  /** The day these words last changed, as the page says it. */
  protected readonly CHANGED = '4 December 2026';

  protected readonly shop = inject(Shop);
  protected readonly words = inject(Words);
}
