import { Component, computed, inject, input, resource, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { PayoutBank, PayoutPaidForm, PayoutRow, PayoutStatement } from 'ui';
import { Messages } from 'ui';

import { money } from '../catalogue/words';
import { Field, FormState } from '../core/forms';
import { PANEL } from '../core/panel';
import { Server, why } from '../core/server';
import { when } from '../core/time';
import { kind, readReference } from './words';

/**
 * The statement of one payout, to print: the shop and the seller as they were named that day, the things that are now
 * the seller's, and the sums with their rates. It is also the shop's invoice for its commission. Who looks after the
 * money sees the whole bank account while the payout is due, which goes into the log, and marks it paid with the
 * bank's number for the payment. A seller sees the statements of their own payouts only.
 */
@Component({
  selector: 'admin-statement-page',
  imports: [RouterLink, Field],
  template: `
    <div class="in page">
      <p class="back">
        <a class="lk" [routerLink]="list">{{ panel.seller ? 'Your payouts' : 'Payouts to sellers' }}</a>
      </p>
      @if (statement.error()) {
        <p class="err" role="alert">{{ trouble() }}</p>
      } @else if (shown(); as s) {
        <h1 class="d">Payout {{ s.payout.number }}</h1>
        <p class="state" role="status">
          @if (s.payout.status === 'paid') {
            Paid {{ when(s.payout.paidAt ?? s.payout.madeAt) }}, the bank's number for it
            <span class="code">{{ s.payout.reference }}</span>.
          } @else {
            Due: made {{ when(s.payout.madeAt) }}, not paid yet.
          }
        </p>
        <div class="two">
          <section aria-labelledby="from-title">
            <h2 class="h" id="from-title">From</h2>
            <p>{{ s.shopName }}</p>
            @if (s.shopAddress) {
              <p class="m">{{ s.shopAddress }}</p>
            }
            @if (s.shopGstin) {
              <p class="m">GSTIN <span class="code">{{ s.shopGstin }}</span></p>
            }
          </section>
          <section aria-labelledby="to-title">
            <h2 class="h" id="to-title">To</h2>
            <p>{{ s.payout.sellerName }}, {{ s.business }}</p>
            <p class="m">{{ s.sellerAddress }}</p>
            <p class="m">GSTIN <span class="code">{{ s.sellerGstin }}</span></p>
            <p class="m">
              Paid into {{ s.holder }}, the account ending in {{ s.bankLast4 }}, IFSC <span class="code">{{ s.ifsc }}</span>
            </p>
          </section>
        </div>

        <table class="lines">
          <caption>The things, now the seller's</caption>
          <thead>
            <tr>
              <th scope="col">Order</th>
              <th scope="col">Thing</th>
              <th scope="col" class="n">How many</th>
              <th scope="col" class="n">Sold for</th>
              <th scope="col" class="n">Without GST</th>
              <th scope="col" class="n">Commission</th>
            </tr>
          </thead>
          <tbody>
            @for (l of s.lines; track $index) {
              <tr>
                <td class="code">{{ l.order }}</td>
                <td>
                  {{ l.name }}
                  @if (kind(l.colour, l.size); as k) {
                    <span class="m">{{ k }}</span>
                  }
                  <span class="m">SKU {{ l.sku }}</span>
                </td>
                <td class="n">{{ l.quantity }}</td>
                <td class="n">{{ money(l.sold) }}</td>
                <td class="n">{{ money(l.taxable) }}</td>
                <td class="n">{{ money(l.commission ?? 0) }} ({{ l.percent }}%)</td>
              </tr>
            }
          </tbody>
        </table>

        <dl class="sums">
          <dt>What shoppers paid</dt>
          <dd>{{ money(s.payout.sales) }}</dd>
          <dt>The same without GST</dt>
          <dd>{{ money(s.taxable) }}</dd>
          <dt>The shop's commission</dt>
          <dd>− {{ money(s.commission) }}</dd>
          @if (s.gstRate != null) {
            <dt>GST on the commission, {{ s.gstRate }}%</dt>
            <dd>− {{ money(s.commissionGst) }}</dd>
          }
          <dt>TCS, GST section 52, {{ s.tcsRate }}%</dt>
          <dd>− {{ money(s.tcs) }}</dd>
          <dt>TDS, Income Tax section 194-O, {{ s.tdsRate }}%</dt>
          <dd>− {{ money(s.tds) }}</dd>
          <dt class="total">Into the bank account</dt>
          <dd class="total">{{ money(s.payout.amount) }}</dd>
        </dl>
        <p class="m">
          The TCS and the TDS are paid to the government in the seller's name, and count as paid by them. The commission
          and the GST on it are the shop's invoice to the seller.
        </p>
        <div class="noprint"><button class="btn s" type="button" (click)="print()">Print</button></div>

        @if (!panel.seller && s.payout.status === 'due') {
          <section class="panel noprint" aria-labelledby="pay-title">
            <h2 class="h" id="pay-title">Pay it</h2>
            @if (bank(); as b) {
              <p>
                Account {{ b.account }}, IFSC <span class="code">{{ b.ifsc }}</span>, in the name of {{ b.holder }}.
              </p>
            } @else {
              <p class="m">The whole account number shows here when asked for, and the log says who looked.</p>
              <div>
                <button class="btn s" type="button" [disabled]="asking()" (click)="showBank(s.payout.id)">
                  Show the whole account number
                </button>
              </div>
            }
            @if (bankTrouble(); as said) {
              <p class="err" role="alert">{{ said }}</p>
            }
            <form class="form" novalidate aria-labelledby="pay-title" (submit)="paid($event, s.payout.id)">
              <admin-field
                label="The bank's number for the payment (UTR)"
                name="reference"
                hint="Once the money went out: the number the bank gives for it."
                [maxlength]="40"
                [plain]="true"
                [error]="paidForm.at('reference')"
              />
              @if (paidForm.general(); as said) {
                <p class="err" role="alert">{{ said }}</p>
              }
              <div><button class="btn p" [disabled]="paidForm.busy()">Mark it paid</button></div>
            </form>
          </section>
        }
      } @else {
        <p class="m" role="status">Asking the server.</p>
      }
    </div>
  `,
  styles: `
    .page {
      max-width: 900px;
    }
    h2,
    p {
      margin: 0;
    }
    .back {
      margin-bottom: 8px;
    }
    .two {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(16rem, 1fr));
      gap: 16px;
      margin: 16px 0;
    }
    .two section {
      display: grid;
      gap: 2px;
      align-content: start;
    }
    .lines {
      width: 100%;
      border-collapse: collapse;
    }
    .lines caption {
      text-align: left;
      font-weight: 600;
      padding-bottom: 6px;
    }
    .lines th,
    .lines td {
      padding: 6px 8px;
      border-bottom: 1px solid var(--line);
      text-align: left;
      vertical-align: top;
    }
    .lines td .m {
      display: block;
    }
    .n {
      text-align: right !important;
      font-variant-numeric: tabular-nums;
      white-space: nowrap;
    }
    .sums {
      display: grid;
      grid-template-columns: 1fr max-content;
      gap: 4px 16px;
      max-width: 520px;
      margin: 16px 0 8px auto;
    }
    .sums dd {
      margin: 0;
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    .total {
      font-weight: 700;
      border-top: 1px solid var(--line);
      padding-top: 4px;
    }
    .code {
      letter-spacing: 0.04em;
    }
    .panel {
      display: grid;
      gap: 12px;
      margin-top: 16px;
    }
    .form {
      max-width: 520px;
    }
    @media print {
      .noprint,
      .back {
        display: none;
      }
    }
  `,
})
export class StatementPage {
  /** From the address: /payouts/12 or /seller/payouts/12 */
  readonly id = input<string>();

  protected readonly panel = inject(PANEL);
  private readonly server = inject(Server);
  private readonly messages = inject(Messages);

  protected readonly list = this.panel.seller ? '/seller/payouts' : '/payouts';
  protected readonly statement = resource({
    params: () => ({ id: this.id() ?? '' }),
    loader: ({ params }) => this.server.get<PayoutStatement>(`${this.panel.api}/payouts/${params.id}`),
  });
  /** The statement, with what changed since it came. */
  private readonly changed = signal<PayoutRow | null>(null);
  protected readonly shown = computed(() => {
    if (!this.statement.hasValue()) return undefined;
    const s = this.statement.value();
    const row = this.changed();
    return row && row.id === s.payout.id ? { ...s, payout: row } : s;
  });
  protected readonly trouble = computed(() => why(this.statement.error()));
  protected readonly bank = signal<PayoutBank | null>(null);
  protected readonly asking = signal(false);
  protected readonly bankTrouble = signal('');
  protected readonly paidForm = new FormState();

  protected readonly when = when;
  protected readonly money = money;
  protected readonly kind = kind;

  protected print(): void {
    window.print();
  }

  protected async showBank(id: number): Promise<void> {
    if (this.asking()) return;
    this.asking.set(true);
    this.bankTrouble.set('');
    try {
      this.bank.set(await this.server.send<PayoutBank>('POST', `/api/admin/payouts/${id}/bank`));
    } catch (e) {
      this.bankTrouble.set(why(e));
    } finally {
      this.asking.set(false);
    }
  }

  protected async paid(event: Event, id: number): Promise<void> {
    const done = await this.paidForm.send(event, async (v) => {
      const form: PayoutPaidForm = { reference: readReference(v.text('reference')) };
      this.changed.set(await this.server.send<PayoutRow>('POST', `/api/admin/payouts/${id}/paid`, form));
      this.bank.set(null);
    });
    if (done) this.messages.say('The payout is marked paid.');
  }
}
