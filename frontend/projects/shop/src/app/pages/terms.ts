import { Component, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { type Help, Rupees } from 'ui';

import { Shop } from '../core/shop';

/**
 * The terms of use: who sells, what an order is, and what each side may expect. Who sells, and where, is what the
 * owner wrote in the admin, as on the help page; the numbers are the shop's own settings. Nothing here takes away a
 * shopper's rights under the law: the page says so.
 */
@Component({
  selector: 'shop-terms',
  imports: [RouterLink, Rupees],
  styleUrl: './policy.css',
  template: `
    @let h = help();
    @let i = shop.info();
    <div class="in page">
      <div class="top">
        <h1 class="d" tabindex="-1">Terms of use</h1>
        <p class="m">The rules for shopping here. Placing an order means you agree to them. Last changed on {{ CHANGED }}.</p>
      </div>

      <section class="panel" aria-labelledby="who">
        <h2 class="h" id="who">Who sells</h2>
        <p>{{ h.seller }} sells everything in this shop, and sends it to you.</p>
        @if (h.address || h.gstin) {
          <dl class="ways">
            @if (h.address) {
              <div>
                <dt>Address</dt>
                <dd class="lines">{{ h.address }}</dd>
              </div>
            }
            @if (h.gstin) {
              <div>
                <dt>GSTIN</dt>
                <dd>{{ h.gstin }}</dd>
              </div>
            }
          </dl>
        }
        <p><a class="lk" routerLink="/help">Help and contact</a> says how to reach us.</p>
      </section>

      <section class="panel" aria-labelledby="account">
        <h2 class="h" id="account">Your account</h2>
        <ul>
          <li>
            You sign in with your mobile number and a code we text to it. Anybody who has your phone can sign in: please
            keep it locked. If you lose it, sign out everywhere from <a class="lk" routerLink="/account">Your account</a>
            on another device.
          </li>
          <li>Please give a mobile number and an address that are yours, or of the person you order for, who agreed.</li>
          <li>You need to be 18 or over to order. A parent or guardian can order for a child, with their own number.</li>
        </ul>
      </section>

      <section class="panel" aria-labelledby="orders">
        <h2 class="h" id="orders">Prices and orders</h2>
        <ul>
          <li>
            Prices are in rupees and include all taxes. Before you order, the page of each product and the checkout show
            the price, what delivery costs, and the day it arrives.
          </li>
          <li>
            Your order is placed when you confirm it, and we text you its number.
            @if (i) {
              An order may have up to {{ i.mostOfOne }} of one thing.
            }
          </li>
          <li>
            When something runs out, or a price in the shop was clearly a mistake, we may cancel the order. We text you
            why, and there is nothing to pay.
          </li>
          <li>
            @if (i?.online) {
              You pay online when you order, on the page of our payment company, or in cash when the parcel comes.
            } @else {
              You pay in cash when the parcel comes.
            }
            @if (i) {
              Cash on delivery is for orders up to {{ i.cashLimit | rupees }}.
            }
          </li>
          <li>
            How delivery, cancelling, returns and refunds work is in
            <a class="lk" routerLink="/returns">Delivery and returns</a>.
          </li>
        </ul>
      </section>

      <section class="panel" aria-labelledby="fair">
        <h2 class="h" id="fair">Using the shop fairly</h2>
        <p>
          Please do not order things you do not mean to take, order to resell them in bulk, use a number that is not
          yours without its owner's yes, or try to harm the shop or the people who use it, such as with programs that
          copy it or break into it. We may cancel orders placed that way.
        </p>
      </section>

      <section class="panel" aria-labelledby="rights">
        <h2 class="h" id="rights">Your rights</h2>
        <ul>
          <li>We answer for the things we sell, as the law of India says. Nothing here takes away your rights under the Consumer Protection Act, 2019.</li>
          <li>
            When something went wrong, please <a class="lk" routerLink="/complaints/new">make a complaint</a>. A person
            answers within 48 hours, and we resolve it within one month. Our grievance officer sees to every one.
          </li>
          <li>
            You can also call the National Consumer Helpline on 1915, or go to a consumer commission, also the one where
            you live.
          </li>
        </ul>
      </section>

      <section class="panel" aria-labelledby="law">
        <h2 class="h" id="law">The law, and changes</h2>
        <ul>
          <li>These terms are under the law of India.</li>
          <li>
            When we change them, the new ones say from which day, here. An order keeps the terms of the day it was
            placed.
          </li>
          <li>What we keep about you, and why, is in <a class="lk" routerLink="/privacy">Privacy</a>.</li>
        </ul>
      </section>

      <p class="also">
        <a class="lk" routerLink="/returns">Delivery and returns</a>
        <a class="lk" routerLink="/privacy">Privacy</a>
        <a class="lk" routerLink="/help">Help and contact</a>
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
}
