import { Component, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { type Help, Words, Sentence } from 'ui';

import { call } from './words';
import { T } from '../words/t';

/**
 * Privacy: what the shop keeps about a person, why, for how long, who else sees it, and how to have it shown, put right
 * or deleted. The data protection law of India (the DPDP Act 2023 and its rules) asks for this in plain words, as a
 * list, with how to complain; until its rules start, the IT rules of 2011 ask for a privacy policy and a grievance
 * officer on the site. Every line here must stay true of the code: when what the shop keeps changes, this page changes
 * with it, on the same day.
 */
@Component({
  selector: 'shop-privacy',
  imports: [RouterLink, T, Sentence],
  styleUrl: './policy.css',
  template: `
    @let h = help();
    <div class="in page">
      <div class="top">
        <h1 class="d" tabindex="-1">{{ 'Privacy' | t }}</h1>
        <p class="m">
          {{ 'What we keep about you, why, for how long, and how to see it, put it right or have it deleted. Last changed on {changed}.' | t: { changed: CHANGED } }}
        </p>
        @if (words.language() === 'hi') {
          <p class="m">{{ 'If the Hindi and the English of this page say different things, the English counts.' | t }}</p>
        }
      </div>

      <section class="panel" aria-labelledby="who">
        <h2 class="h" id="who">{{ 'Who keeps it' | t }}</h2>
        <p>
          {{ '{seller} runs this shop and decides what is kept about you, and why. We keep only what an order needs, and we never sell it.' | t: { seller: h.seller } }}
        </p>
      </section>

      <section class="panel" aria-labelledby="what">
        <h2 class="h" id="what">{{ 'What we keep, and why' | t }}</h2>
        <ul>
          <li>
            <ui-t [text]="'{0}: to sign you in with a code, to text you about your orders, returns and complaints, and for the courier to call when your parcel comes.' | t"><ng-template><strong>{{ 'Your mobile number' | t }}</strong></ng-template></ui-t>
          </li>
          <li>
            <ui-t [text]="'{0}, for each order: to deliver it, to print on its parcel, and for its invoice.' | t"><ng-template><strong>{{ 'Your name and address' | t }}</strong></ng-template></ui-t>
          </li>
          <li>
            <ui-t [text]="'{0}, only if you add one: to send you a copy of every text, and the full copy of a complaint.' | t"><ng-template><strong>{{ 'Your email address' | t }}</strong></ng-template></ui-t>
          </li>
          <li>
            <ui-t [text]="'{0}: to deliver, to put things right, and because the tax law asks us to keep invoices.' | t"><ng-template><strong>{{ 'Your orders, invoices, returns and complaints' | t }}</strong></ng-template></ui-t>
          </li>
          <li>
            <ui-t [text]="'{0}: next to a product and next to your cart, we show what at least 3 different people bought in one order with it in the last year. We only count the orders: we never show who bought what, keep nothing more for it, or follow what you look at. The orders of a deleted account do not count.' | t"><ng-template><strong>{{ '"Often bought with this"' | t }}</strong></ng-template></ui-t>
            &ngsp;<ui-t [text]="'{0} is chosen by our team for each product and uses nothing about you.' | t"><ng-template><strong>{{ '"Goes well with this"' | t }}</strong></ng-template></ui-t>
          </li>
          <li>
            <ui-t [text]="'{0}, only if you write one: everybody can read a review once it shows, with the name you chose for it, never your number. We keep nothing the camera wrote into a photo, such as where it was taken. A review goes when you delete it, or your account.' | t"><ng-template><strong>{{ 'Your reviews and their photos' | t }}</strong></ng-template></ui-t>
          </li>
          <li>
            <ui-t [text]="'{0}, only if you give some: 1 to 5 stars for another seller you received something from. Everybody sees how many buyers rated a seller and the average, never who. Your stars go when you take them back, or delete your account.' | t"><ng-template><strong>{{ 'Your stars for sellers' | t }}</strong></ng-template></ui-t>
          </li>
          <li>
            <ui-t [text]="'{0}, only when you send things back: to send your money. We delete it once the return is closed, and keep only a hidden form such as &quot;ending 1234&quot;, to show where the money went.' | t"><ng-template><strong>{{ 'Your UPI ID or bank account' | t }}</strong></ng-template></ui-t>
          </li>
          <li>
            <ui-t [text]="'{0}: to keep them for you, also before you sign in.' | t"><ng-template><strong>{{ 'Your cart, your wishlist, and "tell me when it is back"' | t }}</strong></ng-template></ui-t>
          </li>
          <li>
            <ui-t [text]="'{0}, only if you ask: the price you said, what it cost then, and the words you agreed to, to send you one text once it costs that or less.' | t"><ng-template><strong>{{ '"Tell me when the price comes down"' | t }}</strong></ng-template></ui-t>
          </li>
          <li>
            <ui-t [text]="'{0}, only if you do: a link, and the name you gave the list. Whoever has the link sees the things on your list and their prices, never your name or your number. The link stops working when you stop sharing, or delete your account.' | t"><ng-template><strong>{{ 'A wishlist you share' | t }}</strong></ng-template></ui-t>
          </li>
          <li>
            <ui-t [text]="'{0}, only if you send one: the name shoppers would see, the business with its PAN and GSTIN, who we talk to, the address the courier picks up from, and the bank account we pay into, to decide and, once we say yes, to pick up and to pay. The account number is kept locked, and our pages show only its last 4 digits.' | t"><ng-template><strong>{{ 'An application to sell here' | t }}</strong></ng-template></ui-t>
          </li>
          <li>
            <ui-t [text]="'{0}, once we said yes to a seller: the customer care phone and email, the website, the Udyam number and the grievance officer the seller writes, to show them on the seller\\'s page and next to their products, as the e-commerce rules ask. The seller changes them whenever they like.' | t"><ng-template><strong>{{ 'How shoppers reach a seller' | t }}</strong></ng-template></ui-t>
          </li>
          <li>
            <ui-t [text]="'{0}: when you agree to something, we keep what you agreed to, and the day.' | t"><ng-template><strong>{{ 'Your yes' | t }}</strong></ng-template></ui-t>
          </li>
          <li>
            <ui-t [text]="'{0}: only scrambled, so nobody here can read them, and only for a day.' | t"><ng-template><strong>{{ 'The codes we text you' | t }}</strong></ng-template></ui-t>
          </li>
          <li>
            <ui-t [text]="'{0}: when you ask for a code or place an order, a scrambled form of your internet address that cannot be turned back into it, to stop anyone who asks for codes again and again. When you start a cart before you sign in, search for something we do not have, or your browser tells us that a page went wrong, we count the same scrambled form for a while, only in the memory of our computers, so that nobody can do that without end.' | t"><ng-template><strong>{{ 'Where you asked from' | t }}</strong></ng-template></ui-t>
          </li>
          <li>
            <ui-t [text]="'{0}: your browser turns your voice into words, and to do that it may send the sound to the company that makes the browser. We only get the words.' | t"><ng-template><strong>{{ 'What you say to search' | t }}</strong></ng-template></ui-t>
          </li>
          <li>
            <ui-t [text]="'{0}, such as when somebody signs in: to keep the shop safe, and because the law asks for it.' | t"><ng-template><strong>{{ 'A record of what happens on our computers' | t }}</strong></ng-template></ui-t>
          </li>
        </ul>
        <p>{{ 'We do not ask for your age, your gender, or anything an order does not need.' | t }}</p>
      </section>

      <section class="panel" aria-labelledby="long">
        <h2 class="h" id="long">{{ 'How long we keep it' | t }}</h2>
        <ul>
          <li>
            {{ 'Orders and their invoices: about 8 years. The tax law asks us to keep them for 6 years after the yearly return of their year is due.' | t }}
          </li>
          <li>{{ 'An order that was never confirmed with its code: 30 days.' | t }}</li>
          <li>{{ 'Your account: until you delete it.' | t }}</li>
          <li>{{ 'Being signed in: 90 days after you last used the shop on a device, then you sign in again.' | t }}</li>
          <li>{{ 'The texts and emails we sent you: 7 days.' | t }}</li>
          <li>{{ 'The codes we text you: 1 day.' | t }}</li>
          <li>{{ 'Where you asked for a code from: 1 day. Where an order came from: only while it waits for its code.' | t }}</li>
          <li>{{ 'Where you started a cart, or searched for something we do not have: 1 hour.' | t }}</li>
          <li>{{ 'Where your browser told us that a page went wrong: 1 day.' | t }}</li>
          <li>{{ 'Your cart and wishlist before you sign in: 30 days after you last changed them.' | t }}</li>
          <li>
            {{ 'An application to sell here: while it waits or after it was refused, until you delete your account. Once we said yes, while we work together, and after that what the law asks us to keep.' | t }}
          </li>
          <li>{{ 'The record of what happens on our computers: 1 year.' | t }}</li>
          <li>
            {{ 'The copies of the whole shop we make in case something breaks: up to 13 months, locked. They are never used to bring one account back: if the whole shop is ever brought back from an older copy, the accounts deleted since then are deleted again.' | t }}
          </li>
        </ul>
        <p>
          {{ 'When you delete your account, we delete what is kept for it at once, except what the law asks us to keep: your orders, set apart, so that the shop shows them to nobody any more, and an application to sell here that we said yes to.' | t }}
        </p>
      </section>

      <section class="panel" aria-labelledby="others">
        <h2 class="h" id="others">{{ 'Who else sees it' | t }}</h2>
        <ul>
          <li>{{ 'The courier: your name, address and mobile number, to bring your parcel and to collect a return.' | t }}</li>
          <li>{{ 'The company that sends our texts, and the one that sends our emails: your number or email address, and the words.' | t }}</li>
          <li>{{ 'The company whose computers run the shop and keep its copies: the copies are locked with a key only we have.' | t }}</li>
          <li>{{ 'The police, a court or another authority, only when the law requires it.' | t }}</li>
        </ul>
        <p>{{ 'We never sell what we keep, show no adverts, and let no other company follow what you do here.' | t }}</p>
      </section>

      <section class="panel" aria-labelledby="browser">
        <h2 class="h" id="browser">{{ 'What we keep in your browser' | t }}</h2>
        <p>{{ 'Small notes, so the shop works. None of them follows you to other sites.' | t }}</p>
        <dl class="ways">
          <div>
            <dt>{{ 'Signed in' | t }}</dt>
            <dd>{{ 'That you are signed in on this device, until you sign out, or 90 days after you last came.' | t }}</dd>
          </div>
          <div>
            <dt>{{ 'Your cart' | t }}</dt>
            <dd>
              {{ 'A random number that finds your cart, your wishlist and the orders placed on this browser before you sign in, for a year. It shows an order until 30 days after it was delivered or cancelled.' | t }}
            </dd>
          </div>
          <div>
            <dt>{{ 'Your PIN code' | t }}</dt>
            <dd>{{ 'To show the day things arrive, for a year.' | t }}</dd>
          </div>
          <div>
            <dt>{{ 'Look and colours' | t }}</dt>
            <dd>{{ 'The look you chose, until you change it.' | t }}</dd>
          </div>
          <div>
            <dt>{{ 'Language' | t }}</dt>
            <dd>{{ 'The language you chose, English or Hindi, for a year.' | t }}</dd>
          </div>
          <div>
            <dt>{{ 'Checkout' | t }}</dt>
            <dd>{{ 'What you typed, while that tab is open, so it is not lost.' | t }}</dd>
          </div>
        </dl>
      </section>

      <section class="panel" aria-labelledby="safe">
        <h2 class="h" id="safe">{{ 'How we keep it safe' | t }}</h2>
        <ul>
          <li>{{ 'Everything between your browser and the shop is sent locked (https).' | t }}</li>
          <li>{{ 'Each person who works here signs in on their own, sees only what their work needs, and what they do is recorded.' | t }}</li>
          <li>{{ 'Codes are kept scrambled, bank details hidden, and the copies of the shop locked.' | t }}</li>
        </ul>
      </section>

      <section class="panel" aria-labelledby="rights">
        <h2 class="h" id="rights">{{ 'Your rights' | t }}</h2>
        <ul>
          <li>
            <ui-t [text]="'To see what we keep about you, and have a copy of it. You can {0} at any time.' | t"><ng-template><a class="lk" routerLink="/account">{{ 'download it in Your account' | t }}</a></ng-template></ui-t>
          </li>
          <li>{{ 'To have it put right, or filled in, when it is wrong or missing.' | t }}</li>
          <li>
            <ui-t [text]="'To have it deleted, except what the law asks us to keep. You can {0} yourself at any time, once nothing of it is on its way.' | t"><ng-template><a class="lk" routerLink="/account/delete">{{ 'delete your account' | t }}</a></ng-template></ui-t>
          </li>
          <li>
            <ui-t [text]="'To take back your yes, as easily as you gave it: stop the texts you asked for, remove your email address in {0}, or delete your account.' | t"><ng-template><a class="lk" routerLink="/account">{{ 'Your account' | t }}</a></ng-template></ui-t>
          </li>
          <li>{{ 'To name a person who may use these rights for you, if you die or cannot use them.' | t }}</li>
          <li>{{ 'To complain, to us first, and then to the Data Protection Board of India.' | t }}</li>
        </ul>
        <p>
          <ui-t [text]="'A copy and deleting your account you can have yourself, at once. For anything else, please {0} from your account, and say what you would like. A person answers within 48 hours, and we do it within one month.' | t"><ng-template><a class="lk" routerLink="/complaints/new">{{ 'write to us' | t }}</a></ng-template></ui-t>
        </p>
      </section>

      <section class="panel" aria-labelledby="leak">
        <h2 class="h" id="leak">{{ 'If something leaks' | t }}</h2>
        <p>
          {{ 'If what we keep about you is ever seen by somebody who should not see it, we tell you without delay, by text or email: what happened, what it means for you, and what you can do. We tell the Data Protection Board of India and CERT-In too, as the law asks.' | t }}
        </p>
      </section>

      <section class="panel" aria-labelledby="young">
        <h2 class="h" id="young">{{ 'Children' | t }}</h2>
        <p>{{ 'You need to be 18 or over to order. A parent or guardian can order for a child, with their own number.' | t }}</p>
      </section>

      <section class="panel" aria-labelledby="ask">
        <h2 class="h" id="ask">{{ 'Questions and complaints' | t }}</h2>
        @if (h.officerName) {
          <p>{{ 'Our grievance officer answers questions about what we keep, and sees to every complaint.' | t }}</p>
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
          <p>
            <ui-t [text]="'{0} says how to reach a person. The name and contacts of our grievance officer come there before the shop opens.' | t"><ng-template><a class="lk" routerLink="/help">{{ 'Help and contact' | t }}</a></ng-template></ui-t>
          </p>
        }
        <p>{{ 'When we change this page, it says from which day, here.' | t }}</p>
      </section>

      <p class="also">
        <a class="lk" routerLink="/terms">{{ 'Terms of use' | t }}</a>
        <a class="lk" routerLink="/returns">{{ 'Delivery and returns' | t }}</a>
        <a class="lk" routerLink="/help">{{ 'Help and contact' | t }}</a>
      </p>
    </div>
  `,
})
export class PrivacyScreen {
  /** Who keeps the data, and how to reach the grievance officer, as the owner wrote them. */
  readonly help = input.required<Help>();

  /** The day these words last changed, as the page says it. */
  protected readonly CHANGED = '9 December 2026';

  protected readonly call = call;
  protected readonly words = inject(Words);
}
