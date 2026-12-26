import { Component, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Contact, ContactForm, SellerAccount } from 'ui';
import { Messages } from 'ui';

import { Field, FormState } from '../core/forms';
import { Server, why } from '../core/server';
import { when } from '../core/time';

/**
 * The one page of a seller: how their seller account stands, the details the shop has of them, and how shoppers reach
 * them, which the seller writes here: the e-commerce rules ask the shop to show it next to everything they sell, so
 * nothing of theirs is on sale until it is written. The bank account shows only its last 4 digits. To change a detail,
 * the seller asks the shop; their password and their phone are on their account page. The stars their buyers gave
 * them show at the top, as shoppers see them.
 */
@Component({
  selector: 'admin-seller-page',
  imports: [RouterLink, Field],
  template: `
    <div class="in page">
      <h1 class="d">Your seller account</h1>
      @if (trouble(); as said) {
        <p class="err" role="alert">{{ said }}</p>
      } @else if (me(); as s) {
        <p class="state">
          @if (s.status === 'APPROVED') {
            You sell as <strong>{{ s.shownName }}</strong>{{ s.approvedAt ? ', since ' + when(s.approvedAt) : '' }}.
          } @else {
            Your seller account is stopped.
          }
        </p>
        <p class="m">
          @if (s.rating.ratings; as n) {
            Your buyers rate you {{ s.rating.average.toFixed(1) }} of 5, from {{ n }} {{ n === 1 ? 'buyer' : 'buyers' }}.
          } @else {
            No buyer has rated you yet. A buyer may give you 1 to 5 stars once something they ordered from you was
            delivered; shoppers see how many rated you and the average.
          }
        </p>
        @if (s.status === 'APPROVED' && !s.contact) {
          <p class="warn" role="status">
            Please write below how shoppers reach you. Until you do, nothing of yours is on sale.
          </p>
        }
        @if (s.status === 'APPROVED') {
          <p>
            Add your products, with their sizes, photos, videos and 3D models, and set their prices and stock:
            <a class="lk" routerLink="/seller/products">Your products</a>,
            <a class="lk" routerLink="/seller/stock">Stock and prices</a>.
          </p>
          <p>See the orders that hold your things: <a class="lk" routerLink="/seller/orders">Your orders</a>.</p>
          <p>
            See what the shop paid you, with a statement for each:
            <a class="lk" routerLink="/seller/payouts">Your payouts</a>.
          </p>
        }
        <section class="panel" aria-labelledby="details-title">
          <h2 class="h" id="details-title">What the shop has of you</h2>
          <dl class="facts">
            <dt>Name shoppers see</dt>
            <dd>{{ s.shownName }}</dd>
            <dt>Name of the business</dt>
            <dd>{{ s.businessName }}</dd>
            <dt>Who we talk to</dt>
            <dd>{{ s.contactName }}</dd>
            <dt>Mobile number</dt>
            <dd>{{ s.mobile }}</dd>
            <dt>E-mail address</dt>
            <dd>{{ s.email }}</dd>
            <dt>PAN</dt>
            <dd class="code">{{ s.pan }}</dd>
            <dt>GSTIN</dt>
            <dd class="code">{{ s.gstin }}</dd>
            <dt>Pickup address</dt>
            <dd>{{ s.address }}, {{ s.town }}, {{ s.state }} {{ s.pin }}</dd>
            <dt>Bank account</dt>
            <dd>{{ s.holder }}, the number ending in {{ s.bankLast4 }}, IFSC <span class="code">{{ s.ifsc }}</span></dd>
            <dt>Applied</dt>
            <dd>{{ when(s.appliedAt) }}</dd>
          </dl>
          <p class="m">
            To change one of these, please tell the shop. Your password and your phone for the codes are on
            <a class="lk" routerLink="/account">your account page</a>.
          </p>
        </section>
        @if (s.status === 'APPROVED') {
          @let c = s.contact;
          <section class="panel" aria-labelledby="contact-title">
            <h2 class="h" id="contact-title">How shoppers reach you</h2>
            <p class="m">
              The shop shows these on your page, which every product of yours links to, with your name shoppers see,
              your business, your pickup address and your GSTIN. The e-commerce rules ask for your customer care and a
              grievance officer who answers complaints within 48 hours and resolves them within one month.
            </p>
            <form class="form" novalidate aria-labelledby="contact-title" (submit)="saveContact($event)">
              <admin-field
                label="Customer care phone"
                name="carePhone"
                type="tel"
                inputmode="tel"
                hint="Such as 98765 43210, 080 4123 4567 or 1800 123 4567."
                [value]="c?.carePhone ?? ''"
                [maxlength]="30"
                [error]="contactForm.at('carePhone')"
              />
              <admin-field
                label="Customer care email"
                name="careEmail"
                type="email"
                inputmode="email"
                hint="Such as help@example.com"
                [value]="c?.careEmail ?? ''"
                [maxlength]="120"
                [plain]="true"
                [error]="contactForm.at('careEmail')"
              />
              <admin-field
                label="Website"
                name="website"
                hint="If you have one, such as https://www.example.com"
                [value]="c?.website ?? ''"
                [maxlength]="200"
                [plain]="true"
                [error]="contactForm.at('website')"
              />
              <admin-field
                label="Udyam registration number"
                name="udyam"
                hint="If the business has one, such as UDYAM-RJ-17-0012345."
                [value]="c?.udyam ?? ''"
                [maxlength]="19"
                [plain]="true"
                [error]="contactForm.at('udyam')"
              />
              <admin-field
                label="Grievance officer"
                name="officerName"
                hint="The person who answers complaints: their full name."
                [value]="c?.officerName ?? ''"
                [maxlength]="80"
                [error]="contactForm.at('officerName')"
              />
              <admin-field
                label="Their designation"
                name="officerDesignation"
                hint="What they are in the business, such as: Owner, or Customer care manager."
                [value]="c?.officerDesignation ?? ''"
                [maxlength]="80"
                [error]="contactForm.at('officerDesignation')"
              />
              <admin-field
                label="Their phone"
                name="officerPhone"
                type="tel"
                inputmode="tel"
                hint="A phone number, an email address below, or both."
                [value]="c?.officerPhone ?? ''"
                [maxlength]="30"
                [error]="contactForm.at('officerPhone')"
              />
              <admin-field
                label="Their email"
                name="officerEmail"
                type="email"
                inputmode="email"
                [value]="c?.officerEmail ?? ''"
                [maxlength]="120"
                [plain]="true"
                [error]="contactForm.at('officerEmail')"
              />
              @if (contactForm.general(); as said) {
                <p class="err" role="alert">{{ said }}</p>
              }
              <div><button class="btn p" [disabled]="contactForm.busy()">Save how shoppers reach you</button></div>
            </form>
          </section>
        }
      } @else {
        <p class="m" role="status">Asking the server.</p>
      }
    </div>
  `,
  styles: `
    .state,
    .warn,
    .panel {
      max-width: 720px;
    }
    .panel {
      display: grid;
      gap: 12px;
    }
    h2,
    p {
      margin: 0;
    }
    .facts {
      display: grid;
      grid-template-columns: minmax(120px, max-content) 1fr;
      gap: 4px 16px;
      margin: 0;
    }
    .facts dt {
      color: var(--mut);
    }
    .facts dd {
      margin: 0;
      overflow-wrap: anywhere;
    }
    .code {
      letter-spacing: 0.04em;
    }
    .warn {
      padding: 10px 14px;
      border: 1px solid var(--line);
      border-left: 6px solid var(--pop);
      border-radius: var(--radius);
      background: var(--s2);
    }
    .form {
      max-width: 640px;
    }
  `,
})
export class SellerPage {
  private readonly server = inject(Server);
  private readonly messages = inject(Messages);

  protected readonly me = signal<SellerAccount | null>(null);
  protected readonly trouble = signal('');
  protected readonly contactForm = new FormState();
  protected readonly when = when;

  constructor() {
    this.server
      .get<SellerAccount>('/api/seller/me')
      .then((me) => this.me.set(me))
      .catch((e: unknown) => this.trouble.set(why(e)));
  }

  protected async saveContact(event: Event): Promise<void> {
    const done = await this.contactForm.send(event, async (v) => {
      // the server tidies the spaces and the capital letters, and says what is wrong field by field
      const form: ContactForm = {
        carePhone: v.text('carePhone'),
        careEmail: v.text('careEmail'),
        website: v.text('website'),
        udyam: v.text('udyam'),
        officerName: v.text('officerName'),
        officerDesignation: v.text('officerDesignation'),
        officerPhone: v.text('officerPhone'),
        officerEmail: v.text('officerEmail'),
      };
      const contact = await this.server.send<Contact>('PUT', '/api/seller/me/contact', form);
      this.me.update((me) => (me ? { ...me, contact } : me));
    });
    if (done) this.messages.say('How shoppers reach you is saved.');
  }
}
