import { afterNextRender, Component, computed, inject, Injector, resource, signal } from '@angular/core';
import type { CloseDifference, MatchDifference, PaymentsDone, PaymentsView, StuckRefund } from 'ui';
import { Messages } from 'ui';

import { Area } from '../catalogue/fields';
import { count, mistake } from '../catalogue/words';
import { FormState } from '../core/forms';
import { Server, why } from '../core/server';
import { when } from '../core/time';

const API = '/api/admin/payments';

/** What a difference is, in a few words. */
const KINDS: Readonly<Record<MatchDifference['kind'], string>> = {
  NOT_HERE: 'Only at the gateway',
  NOT_THERE: 'Only at the shop',
  AMOUNT: 'Another amount',
};

/** A day in India, as a date field writes it, such as 2026-12-04: today, or some days or years before. */
function indianDay(daysBefore: number, yearsBefore = 0): string {
  const today = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata' }).format(new Date());
  const [year, month, day] = today.split('-').map(Number);
  const then = new Date(Date.UTC((year ?? 0) - yearsBefore, (month ?? 1) - 1, (day ?? 1) - daysBefore));
  return then.toISOString().slice(0, 10);
}

/**
 * The money paid online, for who looks after the money. Each morning the shop matches the day before with the payment
 * gateway: every payment and refund must be there on both sides, of the same amount. What differs waits here until
 * somebody looks into it and closes it with the reason. A refund the gateway kept saying no to for 3 days has failed,
 * and is sent again from here.
 */
@Component({
  selector: 'admin-payments-page',
  imports: [Area],
  template: `
    <div class="in page">
      <h1 class="d">Online payments</h1>
      <p class="m intro">
        Shoppers who pay online pay on the gateway's own page, and the money confirms their order. Each morning the shop
        matches the day before with the gateway: every payment and every refund must be there on both sides, of the same
        amount. What differs waits here until somebody looks into it and closes it with the reason.
      </p>

      @if (data.error()) {
        <p class="err" role="alert">{{ trouble() }}</p>
        <div><button class="btn p" type="button" (click)="data.reload()">Try again</button></div>
      }
      @if (shown(); as p) {
        <dl class="facts">
          <div><dt>Paying online</dt><dd>{{ p.on ? 'On' : 'Off' }}</dd></div>
          <div><dt>The gateway</dt><dd>{{ p.gateway }}</dd></div>
          <div><dt>Differences to look into</dt><dd>{{ p.differences.length }}{{ p.more ? ' or more' : '' }}</dd></div>
          <div><dt>Refunds that need a person</dt><dd>{{ p.refunds.length }}</dd></div>
        </dl>
        @if (!p.on) {
          <p class="m intro">
            Paying online is off, so shoppers pay cash at the door. It goes on once the gateway's keys are set on the
            server.
          </p>
        }

        <section class="stack" aria-labelledby="differences-title">
          <h2 class="h" id="differences-title" tabindex="-1">Differences to look into</h2>
          @if (p.differences.length) {
            <ul class="lines" aria-labelledby="differences-title">
              @for (d of p.differences; track d.id) {
                <li class="panel">
                  <div class="who">
                    <span class="why">{{ d.said }}</span>
                    <span>
                      {{ d.refund ? 'Refund' : 'Payment' }} <span class="code">{{ d.what }}</span
                      >{{ d.number ? ', of order ' + d.number : '' }}
                    </span>
                    <span class="m">{{ kinds[d.kind] }}, found in the match of {{ d.shown }}</span>
                  </div>
                  <dl class="money">
                    <div><dt>At the shop</dt><dd>{{ d.shop ?? 'none' }}</dd></div>
                    <div><dt>At the gateway</dt><dd>{{ d.theirs ?? 'none' }}</dd></div>
                  </dl>
                  @if (closing() === d.id) {
                    <form class="form close" [id]="'close-' + d.id" novalidate (submit)="close($event, d)">
                      <admin-area
                        label="Why is it closed?"
                        name="reason"
                        hint="Kept with the difference and in the log, for the accountant. Such as: the shopper was paid back by hand on the gateway's website."
                        [rows]="3"
                        [maxlength]="300"
                        [error]="closer.at('reason')"
                      />
                      @if (closer.general(); as said) {
                        <p class="err" role="alert">{{ said }}</p>
                      }
                      <div class="row">
                        <button class="btn p" [disabled]="closer.busy()">Close the difference</button>
                        <button class="btn" type="button" (click)="cancel(d.id)">Cancel</button>
                      </div>
                    </form>
                  } @else {
                    <div class="act">
                      <button class="btn s" type="button" [id]="'closing-' + d.id" (click)="open(d.id)">
                        Close the difference
                      </button>
                    </div>
                  }
                </li>
              }
            </ul>
            @if (p.more) {
              <p class="m">These are the oldest {{ p.differences.length }}. The others come as these are closed.</p>
            }
          } @else {
            <p class="m">Nothing to look into: the shop and the gateway agree on every day matched.</p>
          }
        </section>

        <section class="stack" aria-labelledby="refunds-title">
          <h2 class="h" id="refunds-title" tabindex="-1">Refunds that need a person</h2>
          @if (p.refunds.length) {
            <ul class="lines" aria-labelledby="refunds-title">
              @for (r of p.refunds; track r.id) {
                <li class="panel">
                  <div class="who">
                    <span class="number">{{ r.amount }} for order {{ r.number }}</span>
                    <span class="why">
                      {{
                        r.failed
                          ? 'Failed: the gateway said no for 3 days, so this money did not go back.'
                          : 'Waiting: the gateway says no just now, and the shop tries again every hour.'
                      }}
                    </span>
                    @if (r.trouble) {
                      <span>The gateway said: {{ r.trouble }}</span>
                    }
                    <span class="m">Refund <span class="code">{{ r.reference }}</span>, made {{ when(r.madeAt) }}</span>
                  </div>
                  @if (r.failed) {
                    @if (asking() === r.id) {
                      <div class="act stack" [id]="'again-' + r.id">
                        <p>
                          Send {{ r.amount }} back to the shopper of order {{ r.number }} once more? It goes as a new refund,
                          in place of the one that failed.
                        </p>
                        @if (againWrong(); as said) {
                          <p class="err" role="alert">{{ said }}</p>
                        }
                        <div class="row">
                          <button class="btn p" type="button" [disabled]="sending()" (click)="again(r)">
                            Send {{ r.amount }} again
                          </button>
                          <button class="btn" type="button" (click)="stop(r.id)">Cancel</button>
                        </div>
                      </div>
                    } @else {
                      <div class="act">
                        <button class="btn s" type="button" [id]="'sending-' + r.id" (click)="ask(r.id)">
                          Send again
                        </button>
                      </div>
                    }
                  }
                </li>
              }
            </ul>
          } @else {
            <p class="m">No refund needs a person.</p>
          }
        </section>

        <section class="stack" aria-labelledby="days-title">
          <h2 class="h" id="days-title">Days matched</h2>
          <p class="m intro">
            Each morning the day before is matched by itself. A day can be matched again, such as after a late refund:
            what is found then replaces what was found before, and a difference somebody closed stays closed.
          </p>
          <form class="form" novalidate (submit)="match($event)">
            <div class="field">
              <label class="l" for="payments-day">The day to match</label>
              <input
                id="payments-day"
                class="field-in"
                name="day"
                type="date"
                [value]="yesterday"
                [min]="yearAgo"
                [max]="yesterday"
                [attr.aria-invalid]="matcher.at('day') ? true : null"
                [attr.aria-describedby]="matcher.at('day') ? 'payments-day-error' : null"
              />
              @if (matcher.at('day'); as said) {
                <p class="err" id="payments-day-error">{{ said }}</p>
              }
            </div>
            @if (matcher.general(); as said) {
              <p class="err" role="alert">{{ said }}</p>
            }
            <div>
              <button class="btn p" [disabled]="matcher.busy()">
                {{ matcher.busy() ? 'Asking the gateway…' : 'Match this day' }}
              </button>
            </div>
          </form>
          @if (p.days.length) {
            <!-- slides sideways on a small screen: also with the keys, once it has the focus -->
            <div class="wide" tabindex="0" role="region" aria-label="The table of the days">
              <table aria-labelledby="days-title">
                <thead>
                  <tr>
                    <th scope="col">Day</th>
                    <th scope="col">Payments</th>
                    <th scope="col">Refunds</th>
                    <th scope="col">Paid into the bank</th>
                    <th scope="col">Fees</th>
                    <th scope="col">Differences open</th>
                  </tr>
                </thead>
                <tbody>
                  @for (d of p.days; track d.day) {
                    <tr>
                      <th scope="row">
                        {{ d.shown }}
                        <span class="m">Matched {{ when(d.matchedAt) }}</span>
                      </th>
                      <td>{{ d.paid }} <span class="m">{{ counted(d.payments, 'payment') }}</span></td>
                      <td>{{ d.refunded }} <span class="m">{{ counted(d.refunds, 'refund') }}</span></td>
                      <td>{{ d.settled }}</td>
                      <td>{{ d.fees }}</td>
                      <td [class.why]="d.open > 0">{{ d.open || 'None' }}</td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          } @else {
            <p class="m">No day of the last 30 is matched yet.</p>
          }
        </section>
      } @else if (!data.error()) {
        <p class="m" role="status">Asking the server.</p>
      }
    </div>
  `,
  styles: `
    .intro {
      max-width: 72ch;
    }
    .lines {
      display: grid;
      gap: 8px;
      width: 100%;
      padding: 0;
      list-style: none;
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
      overflow-wrap: anywhere;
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
    .close {
      grid-column: 1 / -1;
    }
    .close {
      width: min(100%, 560px);
    }
    .act p {
      max-width: 72ch;
    }
    h2:focus {
      outline: none;
    }
    .wide {
      width: 100%;
      overflow-x: auto;
    }
    table {
      min-width: 720px;
      border-collapse: collapse;
      font-variant-numeric: tabular-nums;
    }
    th,
    td {
      padding: 10px 16px 10px 0;
      text-align: left;
      vertical-align: top;
      border-bottom: 1px solid var(--line);
    }
    thead th {
      font-size: 14px;
      line-height: 20px;
      font-weight: 600;
      color: var(--mut);
    }
    tbody th {
      font-weight: 600;
    }
    td .m,
    th .m {
      display: block;
      font-size: 14px;
      line-height: 20px;
      font-weight: 400;
    }
    @media (max-width: 640px) {
      .lines > li {
        grid-template-columns: minmax(0, 1fr);
      }
    }
  `,
})
export class PaymentsPage {
  private readonly server = inject(Server);
  private readonly messages = inject(Messages);
  private readonly injector = inject(Injector);

  protected readonly kinds = KINDS;
  protected readonly when = when;
  /** The latest day that can be matched, and the first: the server matches days of the last year only. */
  protected readonly yesterday = indianDay(1);
  protected readonly yearAgo = indianDay(0, 1);

  protected readonly matcher = new FormState();
  protected readonly closer = new FormState();
  /** The difference being closed, and the refund about to be sent again: one at a time. */
  protected readonly closing = signal<number | null>(null);
  protected readonly asking = signal<number | null>(null);
  protected readonly sending = signal(false);
  protected readonly againWrong = signal('');

  protected readonly data = resource({ loader: () => this.server.get<PaymentsView>(API) });
  protected readonly shown = computed(() => (this.data.hasValue() ? this.data.value() : undefined));
  protected readonly trouble = computed(() => why(this.data.error()));

  protected counted(n: number, one: string): string {
    return count(n, one);
  }

  protected async match(event: Event): Promise<void> {
    let done: PaymentsDone | undefined;
    const ok = await this.matcher.send(event, async (v) => {
      const day = v.text('day');
      if (!day) throw mistake('day', 'Please choose a day.');
      done = await this.server.send<PaymentsDone>('POST', `${API}/days/${encodeURIComponent(day)}`);
    });
    if (ok && done) this.took(done);
  }

  protected open(id: number): void {
    this.closer.clear();
    this.closing.set(id);
    this.focus(`#close-${id} textarea`);
  }

  protected cancel(id: number): void {
    this.closing.set(null);
    this.focus(`#closing-${id}`);
  }

  protected async close(event: Event, d: MatchDifference): Promise<void> {
    let done: PaymentsDone | undefined;
    const ok = await this.closer.send(event, async (v) => {
      const text: CloseDifference = { reason: v.text('reason') };
      done = await this.server.send<PaymentsDone>('POST', `${API}/differences/${d.id}/close`, text);
    });
    if (ok && done) {
      this.closing.set(null);
      this.took(done);
      // the difference is gone from the list: the focus goes to the list's heading, not to the bottom of the page
      this.focus('#differences-title');
    }
  }

  protected ask(id: number): void {
    this.againWrong.set('');
    this.asking.set(id);
    this.focus(`#again-${id} .btn.p`);
  }

  protected stop(id: number): void {
    this.asking.set(null);
    this.focus(`#sending-${id}`);
  }

  protected async again(r: StuckRefund): Promise<void> {
    if (this.sending()) return;
    this.sending.set(true);
    this.againWrong.set('');
    try {
      const done = await this.server.send<PaymentsDone>('POST', `${API}/refunds/${r.id}/again`);
      this.asking.set(null);
      this.took(done);
      this.focus('#refunds-title');
    } catch (e) {
      this.againWrong.set(why(e));
    } finally {
      this.sending.set(false);
    }
  }

  /** The page as the server sends it back after a change, and a sentence on what was done. */
  private took(done: PaymentsDone): void {
    this.data.set(done.page);
    this.messages.say(done.said);
  }

  private focus(selector: string): void {
    afterNextRender(
      { write: () => document.querySelector<HTMLElement>(selector)?.focus() },
      { injector: this.injector },
    );
  }
}
