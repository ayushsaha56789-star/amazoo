import { Component, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { CareDetails, Commission, CommissionText, ShopDetails, ShopDetailsText } from 'ui';
import { Messages } from 'ui';

import { Area } from '../catalogue/fields';
import { mistake } from '../catalogue/words';
import { count } from '../catalogue/words';
import { Field, FormState } from '../core/forms';
import { Server, why } from '../core/server';

const API = '/api/admin/shop-details';

/** What the server says too, so that a mistake reads the same wherever it is found. */
export const PERCENT = 'Please write a percent above 0 and below 100, with at most 2 digits after the point.';

/** A percent as people type it, with or without "%": nothing when the field is empty. Throws the mistake at the field. */
export function readCommission(typed: string): number | undefined {
  const plain = typed.replace(/[%\s]/g, '');
  if (!plain) return undefined;
  const percent = Number(plain);
  if (!/^\d{1,2}(\.\d{1,2})?$/.test(plain) || percent <= 0) throw mistake('percent', PERCENT);
  return percent;
}

/**
 * Who sells, as every invoice names them: the legal name, the address and the GSTIN as the GST certificate says them,
 * where parcels that cannot be delivered come back to, and how the invoice numbers start. Below, how shoppers reach a
 * person, as the help page of the shop shows it. Last, what Amazoo keeps of what other sellers sell: until the owner
 * writes it, nothing of theirs is on sale. Only the owner comes here.
 */
@Component({
  selector: 'admin-shop-page',
  imports: [Field, Area, RouterLink],
  template: `
    <div class="in page">
      <h1 class="d">Shop details</h1>
      <p class="m intro">
        Every invoice prints these. Please write them as your GST certificate says them, with your accountant, and in
        English letters: the invoices cannot print other letters yet. An invoice made before a change keeps the details
        it had.
      </p>
      @if (trouble(); as said) {
        <p class="err" role="alert">{{ said }}</p>
      } @else if (details(); as d) {
        @if (d.withoutRate) {
          <p class="panel note" id="without-rate">
            @if (d.gstin) {
              {{ products(d.withoutRate) }} on sale {{ d.withoutRate === 1 ? 'has' : 'have' }} no GST rate yet, so
              {{ d.withoutRate === 1 ? 'its' : 'their' }} orders cannot be packed. Give each one its rate on its page
              under <a class="lk" routerLink="/products">Products</a>.
            } @else {
              {{ products(d.withoutRate) }} on sale {{ d.withoutRate === 1 ? 'has' : 'have' }} no GST rate yet. Give
              each one its rate on its page under <a class="lk" routerLink="/products">Products</a> before you write the GSTIN:
              with a GSTIN, the orders of a product without one cannot be packed.
            }
          </p>
        }
        <form class="form" novalidate (submit)="save($event)">
          <admin-field
            label="Legal name"
            name="legalName"
            hint="The name on your GST certificate, such as: Zq Traders Private Limited. Empty: the invoices name the shop."
            [value]="d.legalName"
            [maxlength]="120"
            [error]="form.at('legalName')"
          />
          <admin-area
            label="Address"
            name="address"
            hint="Your place of business as the GST certificate says it, with the PIN code."
            [rows]="4"
            [value]="d.address"
            [maxlength]="300"
            [error]="form.at('address')"
          />
          <admin-field
            label="GSTIN"
            name="gstin"
            hint="15 letters and digits, such as 29ABCDE1234F1Z5. Until you write it, the invoices have no GST in them."
            [value]="d.gstin"
            [maxlength]="20"
            [plain]="true"
            [error]="form.at('gstin')"
          />
          <admin-area
            label="Return address"
            name="returnAddress"
            hint="Where a parcel that cannot be delivered comes back to: the parcel labels print it. Empty: the address above."
            [rows]="4"
            [value]="d.returnAddress"
            [maxlength]="300"
            [error]="form.at('returnAddress')"
          />
          <admin-field
            label="Invoice numbers start with"
            name="invoicePrefix"
            hint="1 to 3 capital letters or digits, such as AZ for AZ/26-27/000001 (not CN: the credit notes have it). Change it only with your accountant, best on 1 April, when a new financial year starts."
            [value]="d.invoicePrefix"
            [maxlength]="3"
            [plain]="true"
            [error]="form.at('invoicePrefix')"
          />
          @if (form.general(); as said) {
            <p class="err" role="alert">{{ said }}</p>
          }
          <div><button class="btn p" [disabled]="form.busy()">Save the details</button></div>
        </form>
      } @else {
        <p class="m" role="status">Asking the server.</p>
      }
      @if (care(); as c) {
        <h2 class="h" id="care-title">How shoppers reach a person</h2>
        <p class="m intro">
          The help page of the shop shows these. The e-commerce rules ask every shop to show its customer care, and a
          grievance officer who answers complaints: their name, what they are in the shop, and how to reach them. What
          is empty is left out.
        </p>
        <form class="form" novalidate aria-labelledby="care-title" (submit)="saveCare($event)">
          <admin-field
            label="Customer care phone"
            name="phone"
            type="tel"
            inputmode="tel"
            hint="Such as 98765 43210, 080 4123 4567 or 1800 123 4567."
            [value]="c.phone"
            [maxlength]="30"
            [error]="careForm.at('phone')"
          />
          <admin-field
            label="Customer care email"
            name="email"
            type="email"
            inputmode="email"
            hint="Such as help@example.com"
            [value]="c.email"
            [maxlength]="120"
            [plain]="true"
            [error]="careForm.at('email')"
          />
          <admin-field
            label="Hours"
            name="hours"
            hint="When somebody answers, such as: Monday to Saturday, 10 am to 6 pm."
            [value]="c.hours"
            [maxlength]="100"
            [error]="careForm.at('hours')"
          />
          <admin-field
            label="Grievance officer"
            name="officerName"
            hint="The person who answers complaints: their full name."
            [value]="c.officerName"
            [maxlength]="80"
            [error]="careForm.at('officerName')"
          />
          <admin-field
            label="Their designation"
            name="officerDesignation"
            hint="What they are in the shop, such as: Customer care manager."
            [value]="c.officerDesignation"
            [maxlength]="80"
            [error]="careForm.at('officerDesignation')"
          />
          <admin-field
            label="Their phone"
            name="officerPhone"
            type="tel"
            inputmode="tel"
            hint="A phone number, an email address below, or both."
            [value]="c.officerPhone"
            [maxlength]="30"
            [error]="careForm.at('officerPhone')"
          />
          <admin-field
            label="Their email"
            name="officerEmail"
            type="email"
            inputmode="email"
            [value]="c.officerEmail"
            [maxlength]="120"
            [plain]="true"
            [error]="careForm.at('officerEmail')"
          />
          @if (careForm.general(); as said) {
            <p class="err" role="alert">{{ said }}</p>
          }
          <div><button class="btn p" [disabled]="careForm.busy()">Save how shoppers reach a person</button></div>
        </form>
      }
      @if (commission(); as k) {
        <h2 class="h" id="commission-title">Commission</h2>
        <p class="m intro">
          What Amazoo keeps of the price of each thing another seller sells. Until it is written, nothing of other
          sellers is on sale, and their products stay as drafts. Amazoo's own products are not touched by it.
        </p>
        <form class="form" novalidate aria-labelledby="commission-title" (submit)="saveCommission($event)">
          <admin-field
            label="Commission, in percent"
            name="percent"
            inputmode="decimal"
            hint="A percent, with at most 2 digits after the point. Empty: nothing of other sellers is on sale."
            [value]="k.percent === undefined || k.percent === null ? '' : '' + k.percent"
            [maxlength]="6"
            [plain]="true"
            [error]="commissionForm.at('percent')"
          />
          @if (commissionForm.general(); as said) {
            <p class="err" role="alert">{{ said }}</p>
          }
          <div><button class="btn p" [disabled]="commissionForm.busy()">Save the commission</button></div>
        </form>
      }
    </div>
  `,
  styles: `
    .intro,
    .note,
    .form {
      max-width: 640px;
    }
  `,
})
export class ShopPage {
  private readonly server = inject(Server);
  private readonly messages = inject(Messages);

  protected readonly details = signal<ShopDetails | null>(null);
  protected readonly care = signal<CareDetails | null>(null);
  protected readonly trouble = signal('');
  protected readonly form = new FormState();
  protected readonly careForm = new FormState();
  protected readonly commission = signal<Commission | null>(null);
  protected readonly commissionForm = new FormState();

  constructor() {
    void this.load();
  }

  protected products(n: number): string {
    return count(n, 'product');
  }

  protected async save(event: Event): Promise<void> {
    const done = await this.form.send(event, async (v) => {
      // the server tidies the spaces and the capital letters, and says what is wrong field by field
      const text: ShopDetailsText = {
        legalName: v.text('legalName'),
        address: v.text('address'),
        gstin: v.text('gstin'),
        returnAddress: v.text('returnAddress'),
        invoicePrefix: v.text('invoicePrefix'),
      };
      this.details.set(await this.server.send<ShopDetails>('PUT', API, text));
    });
    if (done) this.messages.say('The details of the shop are saved.');
  }

  protected async saveCare(event: Event): Promise<void> {
    const done = await this.careForm.send(event, async (v) => {
      // the server tidies the spaces, and says what is wrong field by field
      const text: CareDetails = {
        phone: v.text('phone'),
        email: v.text('email'),
        hours: v.text('hours'),
        officerName: v.text('officerName'),
        officerDesignation: v.text('officerDesignation'),
        officerPhone: v.text('officerPhone'),
        officerEmail: v.text('officerEmail'),
      };
      this.care.set(await this.server.send<CareDetails>('PUT', `${API}/help`, text));
    });
    if (done) this.messages.say('How shoppers reach a person is saved.');
  }

  protected async saveCommission(event: Event): Promise<void> {
    let said = '';
    const done = await this.commissionForm.send(event, async (v) => {
      const text: CommissionText = { percent: readCommission(v.text('percent')) };
      const saved = await this.server.send<Commission>('PUT', `${API}/commission`, text);
      this.commission.set(saved);
      said = saved.percent
        ? `The commission is ${saved.percent}%: other sellers' products may go on sale.`
        : 'The commission is taken away: nothing of other sellers is on sale.';
    });
    if (done) this.messages.say(said);
  }

  private async load(): Promise<void> {
    try {
      const [details, care, commission] = await Promise.all([
        this.server.get<ShopDetails>(API),
        this.server.get<CareDetails>(`${API}/help`),
        this.server.get<Commission>(`${API}/commission`),
      ]);
      this.details.set(details);
      this.care.set(care);
      this.commission.set(commission);
    } catch (e) {
      this.trouble.set(why(e));
    }
  }
}
