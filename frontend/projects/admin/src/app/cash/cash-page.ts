import {
  afterNextRender,
  Component,
  computed,
  inject,
  Injector,
  input,
  linkedSignal,
  resource,
  signal,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import type { CashList, CashRow, PaidRow, PaymentList, PaymentText, Recorded, Settled } from 'ui';
import { Messages } from 'ui';

import { Area, Cell } from '../catalogue/fields';
import { pageNumber, Query } from '../catalogue/query';
import { count } from '../catalogue/words';
import { Field, FormState } from '../core/forms';
import { Server, why } from '../core/server';
import { when } from '../core/time';

const API = '/api/admin/cash';

/** The lists of the page as the address names them: the parcels by where their cash stands, and the payments. */
const LISTS = ['missing', 'waiting', 'done', 'payments'] as const;
type List = (typeof LISTS)[number];

const NAMES: Readonly<Record<List, string>> = {
  missing: 'Missing',
  waiting: 'Waiting for the courier',
  done: 'Settled',
  payments: 'Payments',
};

const EMPTY: Readonly<Record<List, string>> = {
  missing: 'No cash is missing.',
  waiting: 'No parcel waits for its cash.',
  done: 'No parcel is settled yet.',
  payments: 'No payment from a courier is written down yet.',
};

/** What the page shows: the parcels of one list, or the payments. Both come with the sums of all the cash. */
type Loaded = { readonly kind: 'parcels'; readonly list: CashList } | { readonly kind: 'payments'; readonly list: PaymentList };

/** Today in India, as a date field writes it: 2026-12-03. */
const today = (): string => new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata' }).format(new Date());

/**
 * The cash that couriers collect at the door, for who looks after the money. A courier pays it into the bank later,
 * with a list of the parcels it is for: written down here, it is matched with every parcel. What came short, came too
 * much or is late stays on the Missing list until somebody closes the difference, with the reason.
 */
@Component({
  selector: 'admin-cash-page',
  imports: [RouterLink, Field, Cell, Area],
  template: `
    <div class="in page">
      <h1 class="d">Cash</h1>
      <p class="m intro">
        Couriers collect the cash at the door and pay it into the bank later, with a list of the parcels it is for. Write
        down each payment under Payments: every parcel's cash is matched with it. A parcel whose cash came short, came
        too much or is more than 10 days late is on the Missing list until somebody closes the difference, with the
        reason.
      </p>

      @if (shown(); as s) {
        <dl class="facts">
          <div><dt>Expected at the doors</dt><dd>{{ s.list.sums.expected }}</dd></div>
          <div><dt>Received from couriers</dt><dd>{{ s.list.sums.received }}</dd></div>
          <div><dt>Settled by a person</dt><dd>{{ s.list.sums.settled }}</dd></div>
          <div><dt>Waiting for the courier</dt><dd>{{ s.list.sums.waiting }}</dd></div>
          <div><dt>Missing</dt><dd>{{ s.list.sums.missing }}</dd></div>
          @if (s.list.sums.tooMuch; as over) {
            <div><dt>Paid too much, not settled yet</dt><dd>{{ over }}</dd></div>
          }
        </dl>
        <p class="m small">
          These add up: what was expected is what was received, settled, waiting and missing{{
            s.list.sums.tooMuch ? ', less what was paid too much' : ''
          }}.
        </p>
      }

      <nav class="steps" aria-label="Lists">
        @for (l of lists; track l) {
          <a
            class="btn s"
            [class.p]="l === chosen()"
            [routerLink]="[]"
            [queryParams]="{ list: l, page: null }"
            queryParamsHandling="merge"
            [attr.aria-current]="l === chosen() ? 'page' : null"
          >
            {{ names[l] }} <span class="n">{{ counted(l) }}</span>
          </a>
        }
      </nav>

      @if (chosen() === 'payments') {
        <section class="stack" aria-labelledby="pay-title">
          <h2 class="h" id="pay-title">Write down a payment from a courier</h2>
          <form class="form" novalidate (submit)="record($event)">
            <admin-field
              label="Who paid"
              name="courier"
              value="Shiprocket"
              [maxlength]="60"
              [error]="payer.at('courier')"
            />
            <admin-field
              label="The bank's reference (UTR)"
              name="reference"
              hint="As the bank's statement says it, such as SBIN226123456789."
              [plain]="true"
              [maxlength]="60"
              [error]="payer.at('reference')"
            />
            <div class="field">
              <label class="l" for="cash-paid-on">The day it came into the bank</label>
              <input
                id="cash-paid-on"
                class="field-in"
                name="paidOn"
                type="date"
                [value]="day"
                [max]="day"
                [attr.aria-invalid]="payer.at('paidOn') ? true : null"
                [attr.aria-describedby]="payer.at('paidOn') ? 'cash-paid-on-error' : null"
              />
              @if (payer.at('paidOn'); as said) {
                <p class="err" id="cash-paid-on-error">{{ said }}</p>
              }
            </div>
            <admin-cell
              label="How much came, in rupees"
              name="amount"
              inputmode="decimal"
              hint="As the bank's statement says it, such as 12490 or 12,490.50."
              [maxlength]="30"
              [error]="payer.at('amount')"
            />
            <admin-area
              label="The courier's list"
              name="parcels"
              hint="One parcel a line: its tracking or order number, then its cash, such as: SR1234567890 1249. It may be pasted from a spreadsheet."
              [rows]="8"
              [maxlength]="100000"
              [error]="payer.at('parcels')"
            />
            @if (payer.general(); as said) {
              <p class="err" role="alert">{{ said }}</p>
            }
            <div><button class="btn p" [disabled]="payer.busy()">Write it down</button></div>
          </form>
        </section>
        <h2 class="h" id="paid-title">Payments written down</h2>
      } @else {
        <form class="find" role="search" novalidate (submit)="find($event)">
          <label class="l" for="cash-q">Find a parcel by order number, phone, tracking number or name</label>
          <div class="row">
            <input id="cash-q" class="field-in" name="q" type="search" autocomplete="off" [value]="q() ?? ''" />
            <button class="btn">Find</button>
          </div>
        </form>
      }

      @if (data.error()) {
        <p class="err" role="alert">{{ trouble() }}</p>
        <div><button class="btn p" type="button" (click)="data.reload()">Try again</button></div>
      }
      @if (shown(); as s) {
        <p class="m" role="status">{{ said() }}</p>
        @if (parcels(); as l) {
          <ul class="lines" [class.old]="data.isLoading()" aria-label="Parcels">
            @for (r of l.rows; track r.number) {
              <li class="panel">
                <div class="who">
                  <span class="number">{{ r.number }}</span>
                  <span>{{ r.name }}, {{ r.city }}</span>
                  <span class="m small">{{ delivered(r) }}</span>
                  @if (r.state === 'MISSING') {
                    <span class="why">{{ missing(r) }}</span>
                  }
                </div>
                <dl class="money">
                  <div><dt>Expected</dt><dd>{{ r.expected }}</dd></div>
                  <div><dt>Received</dt><dd>{{ r.received }}</dd></div>
                  @if (r.settled !== zero) {
                    <div><dt>Settled</dt><dd>{{ r.settled }}</dd></div>
                  }
                  @if (r.state !== 'DONE') {
                    <div><dt>{{ r.tooMuch ? 'Paid too much' : 'Open' }}</dt><dd>{{ r.open }}</dd></div>
                  }
                </dl>
                @if (r.state === 'MISSING') {
                  @if (closing() === r.number) {
                    <form class="form close" [id]="'close-' + r.number" novalidate (submit)="close($event, r)">
                      <admin-area
                        label="Why is it closed?"
                        name="reason"
                        hint="Kept in the log of the order, for the accountant. Such as: the courier lost this parcel's cash and paid it with a claim."
                        [rows]="3"
                        [maxlength]="300"
                        [error]="closer.at('reason')"
                      />
                      @if (closer.general(); as said) {
                        <p class="err" role="alert">{{ said }}</p>
                      }
                      <div class="row">
                        <button class="btn p" [disabled]="closer.busy()">
                          {{ r.tooMuch ? 'Settle the ' + r.open + ' paid too much' : 'Close the ' + r.open + ' open' }}
                        </button>
                        <button class="btn" type="button" (click)="cancel(r.number)">Cancel</button>
                      </div>
                    </form>
                  } @else {
                    <div class="act">
                      <button class="btn s" type="button" [id]="'closing-' + r.number" (click)="open(r.number)">
                        Close the difference
                      </button>
                    </div>
                  }
                }
              </li>
            }
          </ul>
        }
        @if (payments(); as l) {
          <ul class="lines" [class.old]="data.isLoading()" aria-labelledby="paid-title">
            @for (p of l.rows; track p.id) {
              <li class="panel payment">
                <div class="who">
                  <span class="number">{{ p.amount }}</span>
                  <span>From {{ p.courier }}, paid on {{ p.day }}</span>
                  <span class="m small">
                    Reference <span class="code">{{ p.reference }}</span>, written down {{ when(p.madeAt) }}{{
                      p.madeBy ? ' by ' + p.madeBy : ''
                    }}
                  </span>
                </div>
                <details>
                  <summary>{{ parcelCount(p.parcels.length) }}</summary>
                  <ul class="paid">
                    @for (x of p.parcels; track x.number) {
                      <li>
                        <span class="number">{{ x.number }}</span>
                        @if (x.tracking) {
                          <span class="m">{{ x.tracking }}</span>
                        }
                        <span>{{ x.amount }}</span>
                        <span class="m">{{ standing(x) }}</span>
                      </li>
                    }
                  </ul>
                </details>
              </li>
            }
          </ul>
        }
        @if (s.list.pages > 1) {
          <nav class="pages" aria-label="Pages">
            @if (s.list.page > 1) {
              <a class="btn s" [routerLink]="[]" [queryParams]="{ page: s.list.page - 1 }" queryParamsHandling="merge">
                Previous page
              </a>
            }
            <span>Page {{ s.list.page }} of {{ s.list.pages }}</span>
            @if (s.list.page < s.list.pages) {
              <a class="btn s" [routerLink]="[]" [queryParams]="{ page: s.list.page + 1 }" queryParamsHandling="merge">
                Next page
              </a>
            }
          </nav>
        }
      } @else if (!data.error()) {
        <p class="m" role="status">Asking the server.</p>
      }
    </div>
  `,
  styles: `
    .intro {
      max-width: 72ch;
    }
    .steps,
    .pages {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 8px;
    }
    .find {
      display: grid;
      gap: 4px;
      max-width: 640px;
    }
    .find .row {
      flex-wrap: nowrap;
    }
    .find input {
      flex: 1;
      min-width: 0;
    }
    .lines {
      display: grid;
      gap: 8px;
      padding: 0;
      list-style: none;
      transition: opacity var(--t-fade) var(--ease);
    }
    .lines > li {
      display: grid;
      grid-template-columns: minmax(0, 1fr) auto;
      gap: 8px 24px;
      align-items: start;
    }
    .who {
      display: grid;
      gap: 2px;
      min-width: 0;
    }
    .number {
      font-variant-numeric: tabular-nums;
      font-weight: 600;
    }
    .why {
      font-weight: 600;
    }
    .money {
      display: flex;
      flex-wrap: wrap;
      gap: 4px 20px;
      margin: 0;
    }
    .money div {
      display: grid;
    }
    .money dt {
      font-size: 14px;
      line-height: 20px;
      color: var(--mut);
    }
    .money dd {
      margin: 0;
      font-weight: 600;
      font-variant-numeric: tabular-nums;
    }
    .act,
    .close,
    details {
      grid-column: 1 / -1;
    }
    .close {
      width: min(100%, 560px);
    }
    summary {
      padding-block: 10px;
      line-height: 24px;
      font-weight: 600;
      cursor: pointer;
    }
    .paid {
      display: grid;
      gap: 4px;
      padding: 0;
      list-style: none;
    }
    .paid li {
      display: flex;
      flex-wrap: wrap;
      gap: 4px 16px;
      font-variant-numeric: tabular-nums;
    }
    .old {
      opacity: 0.6;
    }
    @media (max-width: 640px) {
      .lines > li {
        grid-template-columns: minmax(0, 1fr);
      }
    }
  `,
})
export class CashPage {
  /** From the address: /cash?list=waiting&q=asha&page=2. */
  readonly list = input<string>();
  readonly q = input<string>();
  readonly page = input<string>();

  private readonly server = inject(Server);
  private readonly messages = inject(Messages);
  private readonly injector = inject(Injector);
  private readonly query = new Query();

  protected readonly lists = LISTS;
  protected readonly names = NAMES;
  protected readonly when = when;
  protected readonly zero = '₹0';
  /** The day a payment came, at first today: the latest day it may be. */
  protected readonly day = today();

  protected readonly payer = new FormState();
  protected readonly closer = new FormState();
  /** The order number of the parcel whose difference is being closed: one at a time. */
  protected readonly closing = signal<string | null>(null);

  protected readonly chosen = computed<List>(() => {
    const l = (this.list() ?? '').toLowerCase();
    return (LISTS as readonly string[]).includes(l) ? (l as List) : 'missing';
  });
  protected readonly data = resource({
    params: () => ({ list: this.chosen(), q: (this.q() ?? '').trim(), page: pageNumber(this.page()) }),
    loader: async ({ params }): Promise<Loaded> => {
      const page = String(params.page);
      if (params.list === 'payments') {
        return { kind: 'payments', list: await this.server.get<PaymentList>(`${API}/payments?page=${page}`) };
      }
      const asked = new URLSearchParams({ state: params.list, q: params.q, page });
      return { kind: 'parcels', list: await this.server.get<CashList>(`${API}?${asked}`) };
    },
  });
  /** What was shown last stays while the next list comes, a little paler. */
  protected readonly shown = linkedSignal<Loaded | undefined, Loaded | undefined>({
    source: () => (this.data.hasValue() ? this.data.value() : undefined),
    computation: (now, before) => now ?? before?.value,
  });
  protected readonly parcels = computed(() => {
    const s = this.shown();
    return s?.kind === 'parcels' ? s.list : null;
  });
  protected readonly payments = computed(() => {
    const s = this.shown();
    return s?.kind === 'payments' ? s.list : null;
  });
  protected readonly trouble = computed(() => why(this.data.error()));
  protected readonly said = computed(() => {
    const s = this.shown();
    if (!s) return '';
    if (s.kind === 'payments') return s.list.total ? `${count(s.list.total, 'payment')}.` : EMPTY.payments;
    if (s.list.total) return `${count(s.list.total, 'parcel')}.`;
    return (this.q() ?? '').trim() ? 'Nothing found. Please try other words.' : EMPTY[this.chosen()];
  });

  protected counted(list: List): number {
    const sums = this.shown()?.list.sums;
    if (!sums) return 0;
    switch (list) {
      case 'missing':
        return sums.missingCount;
      case 'waiting':
        return sums.waitingCount;
      case 'done':
        return sums.doneCount;
      case 'payments':
        return sums.payments;
    }
  }

  protected delivered(r: CashRow): string {
    const by = [r.courier && `by ${r.courier}`, r.tracking].filter(Boolean).join(', ');
    return `Delivered ${when(r.deliveredAt)}${by ? ` ${by}` : ''}`;
  }

  /** Why the cash of a parcel is on the Missing list. */
  protected missing(r: CashRow): string {
    if (r.tooMuch) return `The courier paid ${r.open} too much.`;
    if (r.received === this.zero && r.settled === this.zero) return 'Nothing came in 10 days.';
    return `${r.open} did not come.`;
  }

  protected standing(x: PaidRow): string {
    if (x.state === 'DONE') return 'settled';
    if (x.state === 'WAITING') return 'waiting';
    return x.tooMuch ? `${x.open} paid too much` : `${x.open} still open`;
  }

  protected parcelCount(n: number): string {
    return count(n, 'parcel');
  }

  protected find(event: Event): void {
    event.preventDefault();
    const words = (event.target as HTMLFormElement).elements.namedItem('q') as HTMLInputElement;
    void this.query.set({ q: words.value.trim() || null, page: null }, words);
  }

  protected open(number: string): void {
    this.closer.clear();
    this.closing.set(number);
    afterNextRender(
      { write: () => document.querySelector<HTMLElement>(`#close-${number} textarea`)?.focus() },
      { injector: this.injector },
    );
  }

  protected cancel(number: string): void {
    this.closing.set(null);
    afterNextRender(
      { write: () => document.getElementById(`closing-${number}`)?.focus() },
      { injector: this.injector },
    );
  }

  protected async close(event: Event, r: CashRow): Promise<void> {
    let settled: Settled | undefined;
    const done = await this.closer.send(event, async (v) => {
      settled = await this.server.send<Settled>('POST', `${API}/parcels/${r.number}/close`, {
        reason: v.text('reason'),
      });
    });
    if (done && settled) {
      this.closing.set(null);
      this.messages.say(settled.said);
      this.data.reload();
    }
  }

  protected async record(event: Event): Promise<void> {
    const form = event.target as HTMLFormElement;
    let recorded: Recorded | undefined;
    const done = await this.payer.send(event, async (v) => {
      // the server tidies the spaces, reads the amounts as people write them and says what is wrong line by line
      const text: PaymentText = {
        courier: v.text('courier'),
        reference: v.text('reference'),
        paidOn: v.text('paidOn'),
        amount: v.text('amount'),
        parcels: v.text('parcels'),
      };
      recorded = await this.server.send<Recorded>('POST', `${API}/payments`, text);
    });
    if (done && recorded) {
      // who paid and the day stay for the next payment; the rest is for this one only
      for (const name of ['reference', 'amount', 'parcels']) {
        const field = form.elements.namedItem(name);
        if (field instanceof HTMLInputElement || field instanceof HTMLTextAreaElement) field.value = '';
      }
      this.messages.say(recorded.said);
      this.data.reload();
    }
  }
}
