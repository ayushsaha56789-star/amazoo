import { Component, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { ShopDetails, ShopDetailsText } from 'ui';
import { Messages } from 'ui';

import { Area } from '../catalogue/fields';
import { count } from '../catalogue/words';
import { Field, FormState } from '../core/forms';
import { Server, why } from '../core/server';

const API = '/api/admin/shop-details';

/**
 * Who sells, as every invoice names them: the legal name, the address and the GSTIN as the GST certificate says them,
 * where parcels that cannot be delivered come back to, and how the invoice numbers start. Only the owner comes here.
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
            hint="1 to 4 capital letters or digits, such as AZ for AZ/26-27/000001. Change it only with your accountant, best on 1 April, when a new financial year starts."
            [value]="d.invoicePrefix"
            [maxlength]="4"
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
  protected readonly trouble = signal('');
  protected readonly form = new FormState();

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

  private async load(): Promise<void> {
    try {
      this.details.set(await this.server.get<ShopDetails>(API));
    } catch (e) {
      this.trouble.set(why(e));
    }
  }
}
