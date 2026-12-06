import { Component, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Help } from 'ui';

import { call } from './words';

/**
 * Privacy: what the shop keeps about a person, why, for how long, who else sees it, and how to have it shown, put right
 * or deleted. The data protection law of India (the DPDP Act 2023 and its rules) asks for this in plain words, as a
 * list, with how to complain; until its rules start, the IT rules of 2011 ask for a privacy policy and a grievance
 * officer on the site. Every line here must stay true of the code: when what the shop keeps changes, this page changes
 * with it, on the same day.
 */
@Component({
  selector: 'shop-privacy',
  imports: [RouterLink],
  styleUrl: './policy.css',
  template: `
    @let h = help();
    <div class="in page">
      <div class="top">
        <h1 class="d" tabindex="-1">Privacy</h1>
        <p class="m">
          What we keep about you, why, for how long, and how to see it, put it right or have it deleted. Last changed on
          {{ CHANGED }}.
        </p>
      </div>

      <section class="panel" aria-labelledby="who">
        <h2 class="h" id="who">Who keeps it</h2>
        <p>
          {{ h.seller }} runs this shop and decides what is kept about you, and why. We keep only what an order needs, and
          we never sell it.
        </p>
      </section>

      <section class="panel" aria-labelledby="what">
        <h2 class="h" id="what">What we keep, and why</h2>
        <ul>
          <li>
            <strong>Your mobile number</strong>: to sign you in with a code, to text you about your orders, returns and
            complaints, and for the courier to call when your parcel comes.
          </li>
          <li>
            <strong>Your name and address</strong>, for each order: to deliver it, to print on its parcel, and for its
            invoice.
          </li>
          <li>
            <strong>Your email address</strong>, only if you add one: to send you a copy of every text, and the full copy
            of a complaint.
          </li>
          <li>
            <strong>Your orders, invoices, returns and complaints</strong>: to deliver, to put things right, and because
            the tax law asks us to keep invoices.
          </li>
          <li>
            <strong>"Often bought with this"</strong>: next to a product and next to your cart, we show what at least 3
            different people bought in one order with it in the last year. We only count the orders: we never show who
            bought what, keep nothing more for it, or follow what you look at. The orders of a deleted account do not
            count.
          </li>
          <li>
            <strong>Your reviews and their photos</strong>, only if you write one: everybody can read a review once it
            shows, with the name you chose for it, never your number. We keep nothing the camera wrote into a photo,
            such as where it was taken. A review goes when you delete it, or your account.
          </li>
          <li>
            <strong>Your UPI ID or bank account</strong>, only when you send things back: to send your money. We delete it
            once the return is closed, and keep only a hidden form such as "ending 1234", to show where the money went.
          </li>
          <li>
            <strong>Your cart, your wishlist, and "tell me when it is back"</strong>: to keep them for you, also before you
            sign in.
          </li>
          <li>
            <strong>"Tell me when the price comes down"</strong>, only if you ask: the price you said, what it cost
            then, and the words you agreed to, to send you one text once it costs that or less.
          </li>
          <li>
            <strong>A wishlist you share</strong>, only if you do: a link, and the name you gave the list. Whoever has
            the link sees the things on your list and their prices, never your name or your number. The link stops
            working when you stop sharing, or delete your account.
          </li>
          <li>
            <strong>Your yes</strong>: when you agree to something, we keep what you agreed to, and the day.
          </li>
          <li>
            <strong>The codes we text you</strong>: only scrambled, so nobody here can read them, and only for a day.
          </li>
          <li>
            <strong>Where you asked from</strong>: when you ask for a code or place an order, a scrambled form of your
            internet address that cannot be turned back into it, to stop anyone who asks for codes again and again.
            When you start a cart before you sign in, search for something we do not have, or your browser tells us
            that a page went wrong, we count the same scrambled form for a while, only in the memory of our computers,
            so that nobody can do that without end.
          </li>
          <li>
            <strong>What you say to search</strong>: your browser turns your voice into words, and to do that it may send
            the sound to the company that makes the browser. We only get the words.
          </li>
          <li>
            <strong>A record of what happens on our computers</strong>, such as when somebody signs in: to keep the shop
            safe, and because the law asks for it.
          </li>
        </ul>
        <p>We do not ask for your age, your gender, or anything an order does not need.</p>
      </section>

      <section class="panel" aria-labelledby="long">
        <h2 class="h" id="long">How long we keep it</h2>
        <ul>
          <li>
            Orders and their invoices: about 8 years. The tax law asks us to keep them for 6 years after the yearly
            return of their year is due.
          </li>
          <li>An order that was never confirmed with its code: 30 days.</li>
          <li>Your account: until you delete it.</li>
          <li>Being signed in: 90 days after you last used the shop on a device, then you sign in again.</li>
          <li>The texts and emails we sent you: 7 days.</li>
          <li>The codes we text you: 1 day.</li>
          <li>Where you asked for a code from: 1 day. Where an order came from: only while it waits for its code.</li>
          <li>Where you started a cart, or searched for something we do not have: 1 hour.</li>
          <li>Where your browser told us that a page went wrong: 1 day.</li>
          <li>Your cart and wishlist before you sign in: 30 days after you last changed them.</li>
          <li>The record of what happens on our computers: 1 year.</li>
          <li>
            The copies of the whole shop we make in case something breaks: up to 13 months, locked. They are never used
            to bring one account back: if the whole shop is ever brought back from an older copy, the accounts deleted
            since then are deleted again.
          </li>
        </ul>
        <p>
          When you delete your account, we delete what is kept for it at once, except what the law asks us to keep: your
          orders, set apart, so that the shop shows them to nobody any more.
        </p>
      </section>

      <section class="panel" aria-labelledby="others">
        <h2 class="h" id="others">Who else sees it</h2>
        <ul>
          <li>The courier: your name, address and mobile number, to bring your parcel and to collect a return.</li>
          <li>The company that sends our texts, and the one that sends our emails: your number or email address, and the words.</li>
          <li>The company whose computers run the shop and keep its copies: the copies are locked with a key only we have.</li>
          <li>The police, a court or another authority, only when the law requires it.</li>
        </ul>
        <p>We never sell what we keep, show no adverts, and let no other company follow what you do here.</p>
      </section>

      <section class="panel" aria-labelledby="browser">
        <h2 class="h" id="browser">What we keep in your browser</h2>
        <p>Small notes, so the shop works. None of them follows you to other sites.</p>
        <dl class="ways">
          <div>
            <dt>Signed in</dt>
            <dd>That you are signed in on this device, until you sign out, or 90 days after you last came.</dd>
          </div>
          <div>
            <dt>Your cart</dt>
            <dd>
              A random number that finds your cart, your wishlist and the orders placed on this browser before you sign
              in, for a year. It shows an order until 30 days after it was delivered or cancelled.
            </dd>
          </div>
          <div>
            <dt>Your PIN code</dt>
            <dd>To show the day things arrive, for a year.</dd>
          </div>
          <div>
            <dt>Light or dark</dt>
            <dd>The look you chose, until you change it.</dd>
          </div>
          <div>
            <dt>Checkout</dt>
            <dd>What you typed, while that tab is open, so it is not lost.</dd>
          </div>
        </dl>
      </section>

      <section class="panel" aria-labelledby="safe">
        <h2 class="h" id="safe">How we keep it safe</h2>
        <ul>
          <li>Everything between your browser and the shop is sent locked (https).</li>
          <li>Each person who works here signs in on their own, sees only what their work needs, and what they do is recorded.</li>
          <li>Codes are kept scrambled, bank details hidden, and the copies of the shop locked.</li>
        </ul>
      </section>

      <section class="panel" aria-labelledby="rights">
        <h2 class="h" id="rights">Your rights</h2>
        <ul>
          <li>
            To see what we keep about you, and have a copy of it. You can
            <a class="lk" routerLink="/account">download it in Your account</a> at any time.
          </li>
          <li>To have it put right, or filled in, when it is wrong or missing.</li>
          <li>
            To have it deleted, except what the law asks us to keep. You can
            <a class="lk" routerLink="/account/delete">delete your account</a> yourself at any time, once nothing of it is
            on its way.
          </li>
          <li>
            To take back your yes, as easily as you gave it: stop the texts you asked for, remove your email address in
            <a class="lk" routerLink="/account">Your account</a>, or delete your account.
          </li>
          <li>To name a person who may use these rights for you, if you die or cannot use them.</li>
          <li>To complain, to us first, and then to the Data Protection Board of India.</li>
        </ul>
        <p>
          A copy and deleting your account you can have yourself, at once. For anything else, please
          <a class="lk" routerLink="/complaints/new">write to us</a> from your account, and say what you would like. A
          person answers within 48 hours, and we do it within one month.
        </p>
      </section>

      <section class="panel" aria-labelledby="leak">
        <h2 class="h" id="leak">If something leaks</h2>
        <p>
          If what we keep about you is ever seen by somebody who should not see it, we tell you without delay, by text or
          email: what happened, what it means for you, and what you can do. We tell the Data Protection Board of India and
          CERT-In too, as the law asks.
        </p>
      </section>

      <section class="panel" aria-labelledby="young">
        <h2 class="h" id="young">Children</h2>
        <p>You need to be 18 or over to order. A parent or guardian can order for a child, with their own number.</p>
      </section>

      <section class="panel" aria-labelledby="ask">
        <h2 class="h" id="ask">Questions and complaints</h2>
        @if (h.officerName) {
          <p>Our grievance officer answers questions about what we keep, and sees to every complaint.</p>
          <dl class="ways">
            <div>
              <dt>Grievance officer</dt>
              <dd>{{ h.officerName }}, {{ h.officerDesignation }}</dd>
            </div>
            @if (h.officerPhone) {
              <div>
                <dt>Phone</dt>
                <dd><a class="lk" [href]="call(h.officerPhone)">{{ h.officerPhone }}</a></dd>
              </div>
            }
            @if (h.officerEmail) {
              <div>
                <dt>Email</dt>
                <dd><a class="lk" [href]="'mailto:' + h.officerEmail">{{ h.officerEmail }}</a></dd>
              </div>
            }
          </dl>
        } @else {
          <p>
            <a class="lk" routerLink="/help">Help and contact</a> says how to reach a person. The name and contacts of our
            grievance officer come there before the shop opens.
          </p>
        }
        <p>When we change this page, it says from which day, here.</p>
      </section>

      <p class="also">
        <a class="lk" routerLink="/terms">Terms of use</a>
        <a class="lk" routerLink="/returns">Delivery and returns</a>
        <a class="lk" routerLink="/help">Help and contact</a>
      </p>
    </div>
  `,
})
export class PrivacyScreen {
  /** Who keeps the data, and how to reach the grievance officer, as the owner wrote them. */
  readonly help = input.required<Help>();

  /** The day these words last changed, as the page says it. */
  protected readonly CHANGED = '6 December 2026';

  protected readonly call = call;
}
