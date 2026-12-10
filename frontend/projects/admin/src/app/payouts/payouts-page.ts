import { Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { DepartmentCommissionForm, PayoutOverview, PayoutRates, PayoutRatesForm, PayoutRow } from 'ui';
import { Messages } from 'ui';

import { Choice } from '../catalogue/fields';
import { count, money } from '../catalogue/words';
import { Field, FormState } from '../core/forms';
import { Server, why } from '../core/server';
import { Staff } from '../core/staff';
import { when } from '../core/time';
import { rate, readRate } from './words';

const API = '/api/admin/payouts';

/**
 * What the shop pays other sellers. Once the days to send a thing back are over, what a seller sold is theirs: the shop
 * keeps its commission and the GST on it, takes the TCS and TDS the law asks for, and pays the rest into their bank
 * account. This page shows what is due today, makes the payouts, and lists them, each with its statement. The owner
 * writes the rates here, as the accountant confirms them; nothing is paid until they are written.
 */
@Component({
  selector: 'admin-payouts-page',
  imports: [RouterLink, Field, Choice],
  template: `
    <div class="in page">
      <h1 class="d">Payouts to sellers</h1>
      <p class="m intro">
        Once the days to send a thing back are over, what another seller sold is theirs. The shop keeps its commission
        and the GST on it, takes the TCS and the TDS the law asks a marketplace to take, and pays the rest into the
        seller's bank account. Each payout has a statement, which is also the shop's invoice for its commission.
      </p>
      @if (trouble(); as said) {
        <p class="err" role="alert">{{ said }}</p>
      } @else if (page(); as p) {
        <section class="panel" aria-labelledby="rates-title">
          <h2 class="h" id="rates-title">Rates</h2>
          <dl class="facts">
            <dt>Commission</dt>
            <dd>{{ rate(p.rates.commission) }}, <a class="lk" routerLink="/shop">on the Shop details page</a></dd>
            <dt>TCS (GST section 52)</dt>
            <dd>{{ rate(p.rates.tcs) }} of the value without GST</dd>
            <dt>TDS (Income Tax section 194-O)</dt>
            <dd>{{ rate(p.rates.tds) }} of the value without GST</dd>
            <dt>GST on the commission</dt>
            <dd>{{ rate(p.rates.commissionGst) }}, once the shop has a GSTIN</dd>
            @for (d of own(); track d.id) {
              <dt>Commission of {{ d.name }}</dt>
              <dd>{{ rate(d.percent) }}</dd>
            }
          </dl>
          @if (staff.owner()) {
            <p class="m">The accountant confirms each rate before it is written. Empty: not written.</p>
            <form class="form" novalidate aria-label="The tax rates" (submit)="saveRates($event)">
              <admin-field
                label="TCS, in percent"
                name="tcs"
                inputmode="decimal"
                [value]="text(p.rates.tcs)"
                [maxlength]="6"
                [plain]="true"
                [error]="ratesForm.at('tcs')"
              />
              <admin-field
                label="TDS, in percent"
                name="tds"
                inputmode="decimal"
                [value]="text(p.rates.tds)"
                [maxlength]="6"
                [plain]="true"
                [error]="ratesForm.at('tds')"
              />
              <admin-field
                label="GST on the commission, in percent"
                name="commissionGst"
                inputmode="decimal"
                [value]="text(p.rates.commissionGst)"
                [maxlength]="6"
                [plain]="true"
                [error]="ratesForm.at('commissionGst')"
              />
              @if (ratesForm.general(); as said) {
                <p class="err" role="alert">{{ said }}</p>
              }
              <div><button class="btn p" [disabled]="ratesForm.busy()">Save the rates</button></div>
            </form>
            <form class="form" novalidate aria-label="The commission of a department" (submit)="saveDepartment($event)">
              <admin-choice label="Department" name="department" [options]="departments()" />
              <admin-field
                label="Its own commission, in percent"
                name="percent"
                inputmode="decimal"
                hint="Empty: the department takes the commission of the Shop details page."
                [maxlength]="6"
                [plain]="true"
                [error]="departmentForm.at('percent')"
              />
              @if (departmentForm.general(); as said) {
                <p class="err" role="alert">{{ said }}</p>
              }
              <div><button class="btn s" [disabled]="departmentForm.busy()">Save the department's commission</button></div>
            </form>
          }
        </section>

        <section class="panel" aria-labelledby="due-title">
          <h2 class="h" id="due-title">Due today</h2>
          @if (p.due.length) {
            <ul class="rows" aria-label="Due today">
              @for (d of p.due; track d.seller) {
                <li>
                  <span class="name">{{ d.name }}</span>
                  <span class="m">{{ count(things(d.lines), 'thing') }}</span>
                  <span>{{ money(d.sales) }} sold</span>
                </li>
              }
            </ul>
            @if (makeTrouble(); as said) {
              <p class="err" role="alert">{{ said }}</p>
            }
            <div><button class="btn p" type="button" [disabled]="making()" (click)="make()">Make the payouts</button></div>
          } @else {
            <p class="m" role="status">Nothing is due today.</p>
          }
        </section>

        <section class="panel" aria-labelledby="made-title">
          <h2 class="h" id="made-title">Payouts</h2>
          @if (p.payouts.length) {
            <ul class="rows" aria-label="Payouts">
              @for (r of p.payouts; track r.id) {
                <li>
                  <a class="lk number" [routerLink]="['/payouts', r.id]">{{ r.number }}</a>
                  <span class="name">{{ r.sellerName }}</span>
                  <span>{{ money(r.amount) }} to pay</span>
                  <span class="state" [class.due]="r.status === 'due'">
                    {{ r.status === 'paid' ? 'Paid ' + when(r.paidAt ?? r.madeAt) : 'Due since ' + when(r.madeAt) }}
                  </span>
                </li>
              }
            </ul>
          } @else {
            <p class="m">No payout made yet.</p>
          }
        </section>
      } @else {
        <p class="m" role="status">Asking the server.</p>
      }
    </div>
  `,
  styles: `
    .intro,
    .panel {
      max-width: 820px;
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
      grid-template-columns: minmax(140px, max-content) 1fr;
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
    /* on a phone the long names of the taxes leave no room beside them, so each value goes under its name */
    @media (max-width: 640px) {
      .facts {
        grid-template-columns: minmax(0, 1fr);
      }
      .facts dd + dt {
        margin-top: 8px;
      }
    }
    .rows {
      display: grid;
      gap: 6px;
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .rows li {
      display: flex;
      flex-wrap: wrap;
      align-items: baseline;
      gap: 4px 16px;
    }
    .name {
      flex: 1 1 12rem;
      min-width: 0;
      overflow-wrap: anywhere;
    }
    .number {
      font-variant-numeric: tabular-nums;
    }
    .state.due {
      font-weight: 600;
    }
    .form {
      max-width: 520px;
    }
  `,
})
export class PayoutsPage {
  private readonly server = inject(Server);
  private readonly messages = inject(Messages);
  protected readonly staff = inject(Staff);

  protected readonly page = signal<PayoutOverview | null>(null);
  protected readonly trouble = signal('');
  protected readonly making = signal(false);
  protected readonly makeTrouble = signal('');
  protected readonly ratesForm = new FormState();
  protected readonly departmentForm = new FormState();

  /** The departments with a commission of their own. */
  protected readonly own = computed(() => (this.page()?.rates.departments ?? []).filter((d) => d.percent != null));
  protected readonly departments = computed(() =>
    (this.page()?.rates.departments ?? []).map((d) => ({ value: String(d.id), label: d.name })),
  );

  protected readonly when = when;
  protected readonly money = money;
  protected readonly count = count;
  protected readonly rate = rate;

  constructor() {
    void this.load();
  }

  protected text(percent: number | null | undefined): string {
    return percent === undefined || percent === null ? '' : String(percent);
  }

  protected things(lines: readonly { quantity: number }[]): number {
    return lines.reduce((n, l) => n + l.quantity, 0);
  }

  protected async saveRates(event: Event): Promise<void> {
    const done = await this.ratesForm.send(event, async (v) => {
      const form: PayoutRatesForm = {
        tcs: readRate(v.text('tcs'), 'tcs'),
        tds: readRate(v.text('tds'), 'tds'),
        commissionGst: readRate(v.text('commissionGst'), 'commissionGst'),
      };
      this.rates(await this.server.send<PayoutRates>('PUT', `${API}/rates`, form));
    });
    if (done) this.messages.say('The rates are saved.');
  }

  protected async saveDepartment(event: Event): Promise<void> {
    const done = await this.departmentForm.send(event, async (v) => {
      const form: DepartmentCommissionForm = { percent: readRate(v.text('percent'), 'percent') };
      const id = v.text('department');
      this.rates(await this.server.send<PayoutRates>('PUT', `${API}/rates/departments/${id}`, form));
    });
    if (done) this.messages.say("The department's commission is saved.");
  }

  protected async make(): Promise<void> {
    if (this.making()) return;
    this.making.set(true);
    this.makeTrouble.set('');
    try {
      const made = await this.server.send<PayoutRow[]>('POST', `${API}/make`);
      this.messages.say(made.length ? `${count(made.length, 'payout')} made.` : 'No payout was made.');
      await this.load();
    } catch (e) {
      this.makeTrouble.set(why(e));
    } finally {
      this.making.set(false);
    }
  }

  private rates(rates: PayoutRates): void {
    this.page.update((p) => (p ? { ...p, rates } : p));
  }

  private async load(): Promise<void> {
    try {
      this.page.set(await this.server.get<PayoutOverview>(API));
    } catch (e) {
      this.trouble.set(why(e));
    }
  }
}
