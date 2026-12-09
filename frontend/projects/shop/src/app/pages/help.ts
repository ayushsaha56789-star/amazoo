import { Component, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { type Help, Rupees, Sentence } from 'ui';

import { Shop } from '../core/shop';
import { call, deliveryCost } from './words';
import { T, Tx } from '../words/t';

/**
 * Help and contact: answers first, then a person. The e-commerce rules ask a shop to say how delivery, payment,
 * cancelling, returns and refunds work, and to show its customer care, its grievance officer and who sells, with their
 * address. The owner writes the contacts in the admin; what is not written yet is left out.
 */
@Component({
  selector: 'shop-help',
  imports: [RouterLink, Rupees, T, Sentence, Tx],
  template: `
    @let h = help();
    @let i = shop.info();
    <div class="in page">
      <h1 class="d" tabindex="-1">{{ 'Help and contact' | t }}</h1>
      <p class="m">{{ 'Most answers are right here. When yours is not, a person is glad to help.' | t }}</p>

      <section class="answers" aria-labelledby="answers">
        <h2 class="h" id="answers">{{ 'Answers' | t }}</h2>
        <details class="panel">
          <summary>{{ 'When does my order arrive?' | t }}</summary>
          <p>
            <ui-t [text]="'Every product shows the day it arrives at your PIN code before you order. We text you when it leaves us and on the day it comes, and {0} shows where it is.' | t"><ng-template><a class="lk" routerLink="/orders">{{ 'Your orders' | t }}</a></ng-template></ui-t>
          </p>
        </details>
        <details class="panel">
          <summary>{{ 'How do I pay?' | t }}</summary>
          <p>
            @if (i?.online) {
              {{ 'Online when you order, with UPI, a card, net banking or a wallet, on the page of our payment company; or in cash, to the courier, when the parcel comes.' | t }}
            } @else {
              {{ 'In cash, to the courier, when the parcel comes.' | t }}
            }
            @if (i) {
              {{ 'Cash on delivery is for orders up to {cashLimit}.' | t: { cashLimit: (i.cashLimit | rupees) } }}
            }
          </p>
        </details>
        @if (i) {
          <details class="panel">
            <summary>{{ 'What does delivery cost?' | t }}</summary>
            <p>{{ deliveryCost(i.deliveryCharge, i.freeFrom) | tx }}</p>
          </details>
        }
        <details class="panel">
          <summary>{{ 'Can I cancel an order?' | t }}</summary>
          <p>
            <ui-t [text]="'Yes, until it leaves us: open it in {0} and press Cancel order. There is nothing to pay.' | t"><ng-template><a class="lk" routerLink="/orders">{{ 'Your orders' | t }}</a></ng-template></ui-t>
          </p>
        </details>
        <details class="panel">
          <summary>{{ 'How do I send something back?' | t }}</summary>
          <p>
            <ui-t [text]="'Most things within 7 days of delivery, and the page of each product says its own days. Open the order in {0} and press Send things back; if you ordered without signing in, sign in with the number of the order first. Please keep the things unused, with their tags, in their box: a courier collects them from your door.' | t"><ng-template><a class="lk" routerLink="/orders">{{ 'Your orders' | t }}</a></ng-template></ui-t>
          </p>
        </details>
        <details class="panel">
          <summary>{{ 'When do I get my money back?' | t }}</summary>
          <p>
            {{ 'When the things are back with us and checked, we send the money, and text you when it is sent: back to how you paid for an order paid online, or else to the UPI ID or bank account you gave. The page of the order shows each step.' | t }}
          </p>
        </details>
        <details class="panel">
          <summary>{{ 'Can I change the size or colour?' | t }}</summary>
          <p>{{ 'Not yet, we are sorry: please send it back, and order the size or colour you would like.' | t }}</p>
        </details>
        <p class="m">
          <ui-t [text]="'All of it in full: {0}, {1} and {2}.' | t"><ng-template><a class="lk" routerLink="/returns">{{ 'Delivery and returns' | t }}</a></ng-template><ng-template><a class="lk" routerLink="/terms">{{ 'Terms of use' | t }}</a></ng-template><ng-template><a class="lk" routerLink="/privacy">{{ 'Privacy' | t }}</a></ng-template></ui-t>
        </p>
      </section>

      <section class="panel" aria-labelledby="person">
        <h2 class="h" id="person">{{ 'Talk to a person' | t }}</h2>
        @if (h.carePhone || h.careEmail) {
          <dl class="ways">
            @if (h.carePhone) {
              <div>
                <dt>{{ 'Phone' | t }}</dt>
                <dd><a class="lk" [href]="call(h.carePhone)">{{ h.carePhone }}</a></dd>
              </div>
            }
            @if (h.careEmail) {
              <div>
                <dt>{{ 'Email' | t }}</dt>
                <dd><a class="lk" [href]="'mailto:' + h.careEmail">{{ h.careEmail }}</a></dd>
              </div>
            }
            @if (h.careHours) {
              <div>
                <dt>{{ 'Hours' | t }}</dt>
                <dd>{{ h.careHours }}</dd>
              </div>
            }
          </dl>
          <p class="m">{{ 'It helps to have the number of your order at hand: Your orders shows it.' | t }}</p>
        } @else {
          <p class="m">{{ 'Our phone number and email address come here before the shop opens.' | t }}</p>
        }
      </section>

      <section class="panel" aria-labelledby="grievance">
        <h2 class="h" id="grievance">{{ 'Complaints' | t }}</h2>
        <p>
          {{ 'When something went wrong and was not put right, please make a complaint. We text you its number at once, and email you a copy if your account has an email address. A person answers within 48 hours, and we resolve it within one month. Our grievance officer sees to every one.' | t }}
        </p>
        <div class="acts">
          <a class="btn p" routerLink="/complaints/new">{{ 'Make a complaint' | t }}</a>
          <a class="lk" routerLink="/complaints">{{ 'Your complaints' | t }}</a>
        </div>
        @if (h.officerName) {
          <dl class="ways">
            <div>
              <dt>{{ 'Grievance officer' | t }}</dt>
              <dd>{{ h.officerName }}, {{ h.officerDesignation }}</dd>
            </div>
            @if (h.officerPhone) {
              <div>
                <dt>{{ 'Phone' | t }}</dt>
                <dd><a class="lk" [href]="call(h.officerPhone)">{{ h.officerPhone }}</a></dd>
              </div>
            }
            @if (h.officerEmail) {
              <div>
                <dt>{{ 'Email' | t }}</dt>
                <dd><a class="lk" [href]="'mailto:' + h.officerEmail">{{ h.officerEmail }}</a></dd>
              </div>
            }
          </dl>
        } @else {
          <p class="m">{{ 'The name and contacts of our grievance officer come here before the shop opens.' | t }}</p>
        }
      </section>

      <section class="panel" aria-labelledby="about">
        <h2 class="h" id="about">{{ 'About the shop' | t }}</h2>
        <dl class="ways">
          <div>
            <dt>{{ 'Sold by' | t }}</dt>
            <dd>{{ h.seller }}</dd>
          </div>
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
      </section>
    </div>
  `,
  styles: `
    .page {
      display: grid;
      gap: 20px;
      align-content: start;
      padding-block: clamp(24px, 5vw, 56px);
    }
    .page > * {
      max-width: 760px;
    }
    h1,
    h2,
    p {
      margin: 0;
    }
    section {
      display: grid;
      gap: 12px;
    }
    details.panel {
      padding: 0;
    }
    summary {
      padding: 10px 20px;
      line-height: 24px;
      font-weight: 600;
      cursor: pointer;
    }
    details p {
      padding: 0 20px 16px;
    }
    .ways {
      display: grid;
      gap: 8px;
      margin: 0;
    }
    .ways div {
      display: grid;
      grid-template-columns: 10em 1fr;
      gap: 0 16px;
      align-items: baseline;
    }
    dt {
      color: var(--mut);
    }
    dd {
      margin: 0;
      overflow-wrap: anywhere;
    }
    .lines {
      white-space: pre-line;
    }
    .acts {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 8px 20px;
    }
    @media (max-width: 560px) {
      .ways div {
        grid-template-columns: 1fr;
      }
    }
  `,
})
export class HelpScreen {
  /** Who sells and how to reach a person, as the owner wrote them. */
  readonly help = input.required<Help>();

  protected readonly shop = inject(Shop);

  protected readonly deliveryCost = deliveryCost;
  protected readonly call = call;
}
