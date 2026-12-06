import { afterNextRender, Component, computed, inject, Injector, input, linkedSignal, resource, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Messages, type PayeeDetails, type ReturnCase } from 'ui';

import { copy } from '../core/forms';
import { Refused, Server, why } from '../core/server';
import { Staff } from '../core/staff';
import { when } from '../core/time';
import { REASONS, RETURN_NAMES } from './steps';

/** The fields of the forms of this page: what the server says of one of them is shown at it. */
const FIELDS = ['courier', 'tracking', 'link', 'reason', 'reference'];

/**
 * One return: what comes back, where to collect it, how much money goes back and where, and the one button for its
 * next step. Who packs has it collected and checks it; who has the money work sends the money. All of where the money
 * goes is shown only when asked for, and the server writes that to the log. The money of an order paid online goes
 * back by itself, to how it was paid, once the things are back: nobody sends it, and nobody sees where it goes.
 */
@Component({
  selector: 'admin-return-page',
  imports: [RouterLink],
  template: `
    <div class="in page">
      <a class="lk" routerLink="..">All returns</a>
      <h1 class="d">Return of order {{ number() }}</h1>
      @if (back.error()) {
        <p class="err" role="alert">{{ trouble() }}</p>
      }
      @if (shown(); as r) {
        @let w = wrong();
        @let none = r.step === 'REFUSED' || r.step === 'WITHDRAWN';
        <p class="state">
          <b>{{ names[r.step] }}</b> ·
          @if (none) {
            no money goes back
          } @else if (online()) {
            {{ r.back }} {{ r.step === 'REFUNDED' ? 'sent back' : 'goes back' }} online, to how it was paid
          } @else {
            {{ r.back }} {{ r.step === 'REFUNDED' ? 'sent' : 'back' }} to the {{ r.sentTo }}
          }
        </p>

        <section class="panel" aria-labelledby="what">
          <h2 class="h" id="what">What comes back</h2>
          <ul class="things">
            @for (l of r.things; track $index) {
              <li>
                <b>{{ l.quantity }} ×</b> {{ l.name }}@if (l.colour) {, {{ l.colour }}}@if (l.size) {, size {{ l.size }}}
                · {{ l.sum }}
                <span class="m small">SKU {{ l.sku }}</span>
              </li>
            }
          </ul>
          <p>Why: {{ r.reason ? reasons[r.reason] : 'they did not say' }}.</p>
          @if (r.words) {
            <blockquote>{{ r.words }}</blockquote>
          }
        </section>

        <section class="panel" aria-labelledby="from">
          <h2 class="h" id="from">Collect from</h2>
          <address>
            {{ r.address.name }}<br />{{ r.address.house }}<br />
            @if (r.address.area) {
              {{ r.address.area }}<br />
            }
            {{ r.address.city }}, {{ r.address.state }} {{ r.address.pin }}
          </address>
          <p class="m">Mobile number {{ r.phone }}</p>
        </section>

        @if (!none) {
          <section class="panel" aria-labelledby="money">
            <h2 class="h" id="money">Money back</h2>
            <dl class="sums">
              <div>
                <dt>The things</dt>
                <dd>{{ r.amount }}</dd>
              </div>
              @if (r.amount !== r.back) {
                <div>
                  <dt>The delivery charge</dt>
                  <dd>{{ r.delivery }}</dd>
                </div>
              }
              <div class="all">
                <dt>Back to the shopper</dt>
                <dd>{{ r.back }}</dd>
              </div>
            </dl>
            @if (online()) {
              <p>Back online, to how the order was paid: it goes by itself once the things are back and fine.</p>
            } @else {
              <p>To the {{ r.sentTo }}.</p>
            }
          </section>
        }

        <section class="panel act" aria-label="Next step">
          @switch (r.step) {
            @case ('ASKED') {
              @if (packs()) {
                <form class="grid" novalidate (submit)="pickup($event)">
                  <p>Book the pickup with the courier, then write its number here. The shopper gets a text.</p>
                  <label class="l" for="courier">Courier</label>
                  <input
                    id="courier"
                    class="field-in"
                    name="courier"
                    value="Shiprocket"
                    maxlength="60"
                    [attr.aria-invalid]="w['courier'] ? true : null"
                    aria-describedby="courier-said"
                  />
                  <p class="err said" id="courier-said">{{ w['courier'] }}</p>
                  <label class="l" for="tracking">Pickup number (AWB)</label>
                  <input
                    id="tracking"
                    class="field-in"
                    name="tracking"
                    autocomplete="off"
                    maxlength="40"
                    [attr.aria-invalid]="w['tracking'] ? true : null"
                    aria-describedby="tracking-said"
                  />
                  <p class="err said" id="tracking-said">{{ w['tracking'] }}</p>
                  <label class="l" for="link">Link to follow it (if there is one)</label>
                  <input
                    id="link"
                    class="field-in"
                    name="link"
                    type="url"
                    placeholder="https://"
                    [attr.aria-invalid]="w['link'] ? true : null"
                    aria-describedby="link-said"
                  />
                  <p class="err said" id="link-said">{{ w['link'] }}</p>
                  <button class="btn p" [disabled]="busy()">Pickup booked</button>
                </form>
              } @else {
                <p class="m">Who packs books the pickup.</p>
              }
            }
            @case ('COLLECTING') {
              @if (packs()) {
                <form class="grid" novalidate (submit)="received($event)">
                  <p>When the parcel is here, open it and check the things: unused, with their tags, in their box.</p>
                  @if (r.deliveryCharged; as d) {
                    <label class="tick">
                      <input type="checkbox" name="deliveryBack" />
                      <span>Give the delivery charge of {{ d }} back too: the mistake was ours</span>
                    </label>
                  }
                  <button class="btn p" [disabled]="busy()">Back and fine: on the shelf again</button>
                </form>
              } @else {
                <p class="m">Who packs checks the things when they are back.</p>
              }
            }
            @case ('RECEIVED') {
              @if (online()) {
                <p>{{ r.back }} goes back online by itself, to how the order was paid: nothing to send by hand.</p>
                @if (pays()) {
                  <p class="m small">
                    If the gateway says no, <a class="lk" routerLink="/payments">Online payments</a> shows it, to send
                    again.
                  </p>
                }
              } @else if (pays()) {
                <p>Send {{ r.back }} to the {{ r.sentTo }}, then write the bank's reference here.</p>
                @if (payee(); as p) {
                  <div class="payee" role="group" aria-label="Where the money goes">
                    @if (p.to === 'UPI') {
                      <p>
                        UPI ID <b class="code">{{ p.upi }}</b>
                        <button class="btn s" type="button" (click)="copy(p.upi, 'The UPI ID is')">Copy</button>
                      </p>
                    } @else {
                      <p>
                        Account number <b class="code">{{ p.account }}</b>
                        <button class="btn s" type="button" (click)="copy(p.account, 'The account number is')">
                          Copy
                        </button>
                      </p>
                      <p>
                        IFSC <b class="code">{{ p.ifsc }}</b>
                        <button class="btn s" type="button" (click)="copy(p.ifsc, 'The IFSC is')">Copy</button>
                      </p>
                      <p>Name on the account <b>{{ p.holder }}</b></p>
                    }
                    <button class="btn s" type="button" (click)="payee.set(undefined)">Hide</button>
                  </div>
                } @else {
                  <div>
                    <button class="btn" type="button" (click)="show()" [disabled]="busy()">
                      Show where the money goes
                    </button>
                  </div>
                  <p class="m small">Who looks is written to the log.</p>
                }
                <form class="grid" novalidate (submit)="refunded($event)">
                  <label class="l" for="reference">The bank's reference (UTR) of the money sent</label>
                  <input
                    id="reference"
                    class="field-in"
                    name="reference"
                    autocomplete="off"
                    maxlength="60"
                    [attr.aria-invalid]="w['reference'] ? true : null"
                    aria-describedby="reference-said"
                  />
                  <p class="err said" id="reference-said">{{ w['reference'] }}</p>
                  <button class="btn p" [disabled]="busy()">Money sent</button>
                </form>
              } @else {
                <p class="m">Who has the money work sends the money now.</p>
              }
            }
            @default {
              <p class="m">Nothing more to do.</p>
            }
          }
          @if ((r.step === 'ASKED' || r.step === 'COLLECTING') && packs()) {
            <form class="grid refuse" novalidate (submit)="refuse($event)">
              <label class="l" for="reason">Cannot take it back? Write why: the shopper reads this in a text.</label>
              <input
                id="reason"
                class="field-in"
                name="reason"
                maxlength="300"
                autocomplete="off"
                [attr.aria-invalid]="w['reason'] ? true : null"
                aria-describedby="reason-said"
              />
              <p class="err said" id="reason-said">{{ w['reason'] }}</p>
              <button class="btn" [disabled]="busy()">Refuse the return</button>
            </form>
          }
          @if (failed(); as f) {
            <p class="err" role="alert">{{ f }}</p>
          }
        </section>

        @if (r.creditNote; as note) {
          <section class="panel" aria-labelledby="papers">
            <h2 class="h" id="papers">Credit note</h2>
            <p>
              <a class="btn" [href]="creditNoteFile()" download>Download the credit note (PDF)</a>
            </p>
            <p class="m small">
              Credit note {{ note }}, made when the money was sent. It lowers the invoice of the order by what came
              back; the shopper can download it too.
            </p>
          </section>
        }

        <section aria-labelledby="hist">
          <h2 class="h" id="hist">Steps so far</h2>
          <ul class="hist">
            <li>Asked · {{ when(r.askedAt) }}</li>
            @if (r.pickup; as p) {
              <li>
                Pickup booked with {{ p.courier }}, number {{ p.tracking }} · {{ when(p.at) }}
                @if (p.link) {
                  · <a class="lk" [href]="p.link" target="_blank" rel="noopener">Follow it</a>
                }
              </li>
            }
            @if (r.receivedAt; as at) {
              <li>Back with us, on the shelf again · {{ when(at) }}</li>
            }
            @if (r.closedAt; as at) {
              <li>{{ closing(r) }} · {{ when(at) }}</li>
            }
          </ul>
        </section>
      } @else if (!back.error()) {
        <p class="m" role="status">Asking the server.</p>
      }
    </div>
  `,
  styles: `
    .page {
      display: grid;
      gap: 16px;
      max-width: 760px;
    }
    p {
      margin: 0;
    }
    .panel {
      display: grid;
      gap: 8px;
      align-content: start;
    }
    .things,
    .hist {
      display: grid;
      gap: 6px;
      margin: 0;
      padding-left: 1.2em;
    }
    blockquote {
      margin: 0;
      padding: 8px 12px;
      border-left: 3px solid var(--line);
      overflow-wrap: anywhere;
    }
    .sums {
      display: grid;
      gap: 4px;
      margin: 0;
      max-width: 420px;
    }
    .sums div {
      display: flex;
      justify-content: space-between;
      gap: 12px;
    }
    .sums dd {
      margin: 0;
      font-variant-numeric: tabular-nums;
    }
    .sums .all {
      font-weight: 700;
      padding-top: 4px;
      border-top: 1px solid var(--line);
    }
    .grid {
      display: grid;
      gap: 6px;
      max-width: 420px;
    }
    .said:empty {
      display: none;
    }
    .tick {
      display: flex;
      align-items: center;
      gap: 10px;
      min-height: 44px;
      cursor: pointer;
    }
    .tick input {
      width: 20px;
      height: 20px;
      flex: none;
      margin: 0;
    }
    .payee {
      display: grid;
      gap: 8px;
      justify-items: start;
      padding: 12px 16px;
      border-radius: var(--radius);
      border: 1px solid var(--line);
    }
    .payee p {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 8px;
    }
    .code {
      font-variant-numeric: tabular-nums;
      letter-spacing: 0.04em;
      overflow-wrap: anywhere;
    }
    .refuse {
      margin-top: 24px;
    }
  `,
})
export class ReturnPage {
  /** From the address: /returns/123-456-789. */
  readonly number = input.required<string>();

  private readonly server = inject(Server);
  private readonly staff = inject(Staff);
  private readonly messages = inject(Messages);
  private readonly injector = inject(Injector);

  protected readonly names = RETURN_NAMES;
  protected readonly reasons = REASONS;
  protected readonly when = when;
  protected readonly packs = computed(() => this.staff.may('PACKING'));
  protected readonly pays = computed(() => this.staff.may('MONEY'));

  protected readonly busy = signal(false);
  protected readonly failed = signal('');
  /** What the server said of each field, such as {tracking: "…"}. */
  protected readonly wrong = signal<Readonly<Record<string, string>>>({});

  protected readonly back = resource({
    params: () => this.number(),
    loader: ({ params }) => this.server.get<ReturnCase>(`/api/admin/returns/${encodeURIComponent(params)}`),
  });
  /** The answer of the last step, or else the return as loaded; another return in the address starts afresh. */
  private readonly moved = linkedSignal<string, ReturnCase | undefined>({
    source: this.number,
    computation: () => undefined,
  });
  /** All of where the money goes, once asked for: gone again with Hide, after any step, and with the page. */
  protected readonly payee = linkedSignal<string, PayeeDetails | undefined>({
    source: this.number,
    computation: () => undefined,
  });
  protected readonly shown = computed(() => this.moved() ?? (this.back.hasValue() ? this.back.value() : undefined));
  /** The order was paid online: the money goes back to how it was paid, by itself. */
  protected readonly online = computed(() => this.shown()?.refundTo === 'SOURCE');
  protected readonly trouble = computed(() => why(this.back.error()));

  protected pickup(event: Event): Promise<void> {
    const value = this.values(event);
    return this.step('/pickup', { courier: value('courier'), tracking: value('tracking'), link: value('link') || null });
  }

  protected received(event: Event): Promise<void> {
    event.preventDefault();
    const box = (event.target as HTMLFormElement).elements.namedItem('deliveryBack') as HTMLInputElement | null;
    return this.step('/received', { deliveryBack: box?.checked ?? false });
  }

  protected refuse(event: Event): Promise<void> {
    return this.step('/refuse', { reason: this.values(event)('reason') });
  }

  protected refunded(event: Event): Promise<void> {
    return this.step('/refunded', { reference: this.values(event)('reference') });
  }

  /** All of where the money goes. The server writes to the log who looked. */
  protected async show(): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.failed.set('');
    try {
      this.payee.set(await this.server.send<PayeeDetails>('POST', `${this.path()}/details`, {}));
    } catch (e) {
      this.again(e);
    } finally {
      this.busy.set(false);
    }
  }

  protected copy(text: string | undefined, what: string): void {
    if (text) void copy(this.messages, text, what);
  }

  /** The last line of the steps: how the return ended. */
  protected closing(r: ReturnCase): string {
    switch (r.step) {
      case 'REFUNDED':
        return r.refundTo === 'SOURCE'
          ? `Money sent back online, the shop's number of the refund ${r.reference}`
          : `Money sent${r.refundedBy ? ` by ${r.refundedBy}` : ''}, the bank's reference ${r.reference}`;
      case 'REFUSED':
        return `Refused: ${r.refusedBecause ?? ''}`;
      case 'WITHDRAWN':
        return 'Stopped by the shopper';
      default:
        return 'Closed';
    }
  }

  private async step(path: string, body: unknown): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.failed.set('');
    this.wrong.set({});
    try {
      this.moved.set(await this.server.send<ReturnCase>('POST', this.path() + path, body));
      this.payee.set(undefined);
    } catch (e) {
      const at = e instanceof Refused ? Object.entries(e.fields).filter(([name]) => FIELDS.includes(name)) : [];
      if (at.length) {
        this.wrong.set(Object.fromEntries(at));
        afterNextRender(
          { write: () => document.querySelector<HTMLElement>('.act [aria-invalid="true"]')?.focus() },
          { injector: this.injector },
        );
      } else {
        this.again(e);
      }
    } finally {
      this.busy.set(false);
    }
  }

  /** Says what went wrong, and shows the return as it is now: it may have moved on meanwhile. */
  private again(e: unknown): void {
    this.failed.set(why(e));
    this.payee.set(undefined);
    this.moved.set(undefined);
    this.back.reload();
  }

  private values(event: Event): (name: string) => string {
    event.preventDefault();
    const f = (event.target as HTMLFormElement).elements;
    return (name) => ((f.namedItem(name) as HTMLInputElement | null)?.value ?? '').trim();
  }

  /** The credit note of the return as a PDF, made when its money was sent. */
  protected creditNoteFile(): string {
    return `${this.path()}/credit-note`;
  }

  private path(): string {
    return `/api/admin/returns/${encodeURIComponent(this.number())}`;
  }
}
