import { afterNextRender, Component, computed, inject, Injector, input, resource, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { DispatchOrder, OtherParcels, ParcelBack } from 'ui';

import { Refused, Server, why } from '../core/server';
import { when } from '../core/time';
import { STEP_NAMES, UNDELIVERED } from './steps';

type Next = 'packed' | 'shipped' | 'out' | 'delivered';

/** The boxes of the forms below that the server may say something about, each under its box. */
const FIELDS = ['courier', 'tracking', 'link', 'reason', 'words', 'fine', 'damage', 'yes'];

/**
 * One order: what to pack, where it goes, and the one button for its next step. A parcel the courier could not hand
 * over comes back: the staff say why, and check it when it is back. Once 2 parcels to its mobile number were refused
 * at the door, the shopper is called before it is packed: a yes lets it be packed, a no cancels it.
 */
@Component({
  selector: 'admin-dispatch-page',
  imports: [RouterLink],
  template: `
    <div class="in page">
      <a class="lk" routerLink="..">All orders</a>
      <h1 class="d">Order {{ number() }}</h1>
      @if (order.error()) {
        <p class="err" role="alert">{{ trouble() }}</p>
      }
      @if (shown(); as o) {
        @let w = wrong();
        @let undelivered = o.status === 'RETURNING' || o.status === 'BACK';
        <p class="state"><b>{{ names[o.status] }}</b> · {{ due(o) }}</p>
        @if (o.coupon) {
          <p class="m">The coupon <b>{{ o.coupon }}</b> took {{ o.discount }} off the things: the amount above is after it.</p>
        }
        @if (o.others; as x) {
          <p class="warn"><b>Please note:</b> {{ before(x) }}</p>
        }
        @if (o.call?.saidYes; as yes) {
          <p>The shopper said yes on the phone · {{ when(yes) }}</p>
        }

        @if (o.cameBack; as b) {
          <section class="panel" aria-labelledby="back">
            <h2 class="h" id="back">Not delivered</h2>
            <p>{{ reasons[b.reason] }}, as the courier says · {{ when(b.at) }}</p>
            @if (b.words) {
              <p>Written down: {{ b.words }}</p>
            }
            @if (b.checkedAt) {
              <p>Checked {{ when(b.checkedAt) }}: {{ shelved(o, b) }}</p>
              @if (b.damage) {
                <p>Not fine: {{ b.damage }}</p>
              }
            } @else {
              <p class="m">On its way back to the shop. Nothing is to be paid.</p>
            }
          </section>
        }

        <section class="panel" aria-labelledby="pack">
          <h2 class="h" id="pack">What to pack</h2>
          <ul class="things">
            @for (l of o.lines; track $index) {
              <li>
                <b>{{ l.quantity }} ×</b> {{ l.name }}@if (l.colour) {, {{ l.colour }}}@if (l.size) {, size {{ l.size }}}
                <span class="m small">SKU {{ l.sku }}</span>
              </li>
            }
          </ul>
        </section>

        <section class="panel" aria-labelledby="to">
          <h2 class="h" id="to">Ship to</h2>
          <address>
            {{ o.address.name }}<br />{{ o.address.house }}<br />
            @if (o.address.area) {
              {{ o.address.area }}<br />
            }
            {{ o.address.city }}, {{ o.address.state }} {{ o.address.pin }}
          </address>
          <p class="m">Mobile number {{ o.phone }}</p>
        </section>

        @if (o.invoice) {
          <section class="panel" aria-labelledby="papers">
            <h2 class="h" id="papers">Papers to print</h2>
            <p class="files">
              <a class="btn" [href]="paper(o.number, 'invoice')" download>Download the invoice (PDF)</a>
              @if (o.status === 'PACKED' || o.status === 'SHIPPED' || o.status === 'OUT') {
                <a class="btn" [href]="paper(o.number, 'label')" download>Download the label (PDF)</a>
              }
            </p>
            <p class="m small">
              Invoice {{ o.invoice }}.
              @if (o.status === 'CANCELLED') {
                It stays, marked cancelled: the order was cancelled after packing.
              } @else if (undelivered) {
                It stays, marked cancelled: the parcel was not delivered.
              } @else {
                The invoice goes in the box, the label on it: 4 by 6 inches, for a label printer.
              }
            </p>
          </section>
        } @else if (o.status === 'CONFIRMED') {
          <p class="m">Marking it as packed makes its invoice and the label of its parcel, to print.</p>
        }

        @if (o.parcel; as p) {
          <p>
            With {{ p.courier }}, parcel number <b>{{ p.tracking }}</b>
            @if (p.link) {
              · <a class="lk" [href]="p.link" target="_blank" rel="noopener">Follow it</a>
            }
          </p>
        }
        @if (o.cancelledBy) {
          <p>Cancelled by {{ o.cancelledBy === 'The shop' ? 'the shop' : 'the shopper' }}@if (o.cancelReason) {: {{ o.cancelReason }}}</p>
        }

        <section class="panel act" aria-label="Next step">
          @switch (o.status) {
            @case ('CONFIRMED') {
              @if (callDue(o)) {
                <form class="grid" novalidate (submit)="called($event)">
                  <p>
                    <b>Call before packing.</b> Parcels to this mobile number were refused at the door before, so
                    please call the shopper at {{ o.phone }} first. Pack it only if they still want it.
                  </p>
                  <fieldset class="whys">
                    <legend class="l">What did the shopper say?</legend>
                    <label class="tick">
                      <input
                        type="radio"
                        name="answer"
                        value="yes"
                        [attr.aria-invalid]="w['yes'] ? true : null"
                        aria-describedby="answer-said"
                      />
                      <span>Yes, they want it: it may be packed</span>
                    </label>
                    <label class="tick">
                      <input
                        type="radio"
                        name="answer"
                        value="no"
                        [attr.aria-invalid]="w['yes'] ? true : null"
                        aria-describedby="answer-said"
                      />
                      <span>No, they do not want it: cancel it, and they get a text</span>
                    </label>
                  </fieldset>
                  <p class="err said" id="answer-said">{{ w['yes'] }}</p>
                  <button class="btn p" [disabled]="busy()">Save what they said</button>
                  <p class="m small">No answer? Try again later: the order waits here until they answer.</p>
                </form>
              } @else {
                <button class="btn p" type="button" [disabled]="busy()" (click)="move('packed')">Mark as packed</button>
              }
            }
            @case ('PACKED') {
              <form class="grid" novalidate (submit)="ship($event)">
                <label class="l" for="courier">Courier</label>
                <input
                  id="courier"
                  class="field-in"
                  name="courier"
                  value="Shiprocket"
                  [attr.aria-invalid]="w['courier'] ? true : null"
                  aria-describedby="courier-said"
                />
                <p class="err said" id="courier-said">{{ w['courier'] }}</p>
                <label class="l" for="tracking">Parcel number (AWB)</label>
                <input
                  id="tracking"
                  class="field-in"
                  name="tracking"
                  autocomplete="off"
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
                <button class="btn p" [disabled]="busy()">Handed to the courier</button>
              </form>
            }
            @case ('SHIPPED') {
              <button class="btn p" type="button" [disabled]="busy()" (click)="move('out')">Out for delivery</button>
            }
            @case ('OUT') {
              <button class="btn p" type="button" [disabled]="busy()" (click)="move('delivered')">
                {{ o.paidOnline ? 'Delivered' : 'Delivered, cash collected' }}
              </button>
            }
            @case ('RETURNING') {
              <form class="grid" novalidate (submit)="checked($event, o)">
                <p>When the parcel is back, open it and check each thing. What is fine goes back on the shelf.</p>
                @for (l of o.lines; track $index) {
                  <label class="l" [for]="'fine-' + $index">
                    {{ l.quantity }} × {{ l.name }}@if (l.colour) {, {{ l.colour }}}@if (l.size) {, size {{ l.size }}}:
                    how many are fine?
                  </label>
                  <select
                    class="field-in"
                    [id]="'fine-' + $index"
                    [name]="'fine-' + $index"
                    [attr.aria-invalid]="w['fine'] ? true : null"
                    aria-describedby="fine-said"
                  >
                    @for (n of upTo(l.quantity); track n) {
                      <option [value]="n" [selected]="n === l.quantity">{{ n }}</option>
                    }
                  </select>
                }
                <p class="err said" id="fine-said">{{ w['fine'] }}</p>
                <label class="l" for="damage">What was missing or not fine? (only when something was)</label>
                <input
                  id="damage"
                  class="field-in"
                  name="damage"
                  maxlength="300"
                  autocomplete="off"
                  [attr.aria-invalid]="w['damage'] ? true : null"
                  aria-describedby="damage-said"
                />
                <p class="err said" id="damage-said">{{ w['damage'] }}</p>
                <button class="btn p" [disabled]="busy()">Checked: back in the shop</button>
              </form>
            }
            @default {
              <p class="m">Nothing more to do.</p>
            }
          }
          @if (o.status === 'SHIPPED' || o.status === 'OUT') {
            <form class="grid other" novalidate (submit)="notDelivered($event)">
              <fieldset class="whys">
                <legend class="l">Not delivered? Choose why, as the courier says it</legend>
                @for (r of reasonKeys; track r) {
                  <label class="tick">
                    <input
                      type="radio"
                      name="why"
                      [value]="r"
                      [attr.aria-invalid]="w['reason'] ? true : null"
                      aria-describedby="why-said"
                    />
                    <span>{{ reasons[r] }}</span>
                  </label>
                }
              </fieldset>
              <p class="err said" id="why-said">{{ w['reason'] }}</p>
              <label class="l" for="words">What the courier said (only the shop reads it; needed for another reason)</label>
              <input
                id="words"
                class="field-in"
                name="words"
                maxlength="300"
                autocomplete="off"
                [attr.aria-invalid]="w['words'] ? true : null"
                aria-describedby="words-said"
              />
              <p class="err said" id="words-said">{{ w['words'] }}</p>
              <button class="btn" [disabled]="busy()">Not delivered: it comes back</button>
            </form>
          }
          @if (o.status === 'CONFIRMED' || o.status === 'PACKED') {
            <form class="grid other" novalidate (submit)="cancel($event)">
              <label class="l" for="reason">Cancel it? Write why: the shopper reads this in a text.</label>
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
              <button class="btn" [disabled]="busy()">Cancel the order</button>
            </form>
          }
          @if (failed(); as f) {
            <p class="err" role="alert">{{ f }}</p>
          }
        </section>

        <section aria-labelledby="hist">
          <h2 class="h" id="hist">Steps so far</h2>
          <ul class="hist">
            @for (s of o.steps; track $index) {
              <li>{{ names[s.step] ?? s.step }} · {{ when(s.at) }}</li>
            }
          </ul>
        </section>
      } @else if (!order.error()) {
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
    .things,
    .hist {
      display: grid;
      gap: 6px;
      padding-left: 1.2em;
    }
    .grid {
      display: grid;
      gap: 6px;
      max-width: 420px;
    }
    .other {
      margin-top: 24px;
    }
    .said:empty {
      display: none;
    }
    .whys {
      display: grid;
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
      accent-color: var(--acc);
    }
    .warn {
      padding: 10px 14px;
      border: 1px solid var(--line);
      border-left: 6px solid var(--pop);
      border-radius: var(--radius);
      background: var(--s2);
    }
    .files {
      display: flex;
      flex-wrap: wrap;
      gap: 8px;
    }
    .small {
      font-size: 14px;
    }
  `,
})
export class DispatchPage {
  /** From the address: /orders/123-456-789. */
  readonly number = input.required<string>();

  private readonly server = inject(Server);
  private readonly injector = inject(Injector);

  protected readonly names = STEP_NAMES;
  protected readonly reasons = UNDELIVERED;
  protected readonly reasonKeys = Object.keys(UNDELIVERED);
  protected readonly when = when;
  protected readonly busy = signal(false);
  protected readonly failed = signal('');
  /** What the server said of each box, such as {tracking: "…"}. */
  protected readonly wrong = signal<Readonly<Record<string, string>>>({});

  protected readonly order = resource({
    params: () => this.number(),
    loader: ({ params }) => this.server.get<DispatchOrder>(`/api/admin/orders/${encodeURIComponent(params)}`),
  });
  /** The answer of the last step, or else the order as loaded. */
  private readonly moved = signal<DispatchOrder | undefined>(undefined);
  protected readonly shown = computed(() => this.moved() ?? (this.order.hasValue() ? this.order.value() : undefined));
  protected readonly trouble = computed(() => why(this.order.error()));

  /** The invoice or the label of the order as a PDF, which the server sends as a file to save and print. */
  protected paper(number: string, which: 'invoice' | 'label'): string {
    return `/api/admin/orders/${encodeURIComponent(number)}/${which}`;
  }

  /** What the courier collects at the door, or why nothing; paid online, what goes back to the shopper. */
  protected due(o: DispatchOrder): string {
    if (o.paidOnline) {
      return o.status === 'CANCELLED' || o.status === 'RETURNING' || o.status === 'BACK'
        ? `paid online, and the ${o.total} goes back to the shopper`
        : `${o.total} paid online, so there is nothing to collect`;
    }
    if (o.status === 'CANCELLED') return 'no cash to collect';
    return o.status === 'RETURNING' || o.status === 'BACK'
      ? 'not delivered, so there is no cash to collect'
      : `${o.total} to collect in cash`;
  }

  /** What came back before for the same mobile number, so that whoever packs or sends it knows. */
  protected before(x: OtherParcels): string {
    if (x.back === 1) {
      return x.refused
        ? 'Another parcel for this mobile number came back: it was refused at the door.'
        : 'Another parcel for this mobile number came back: it was not delivered.';
    }
    if (!x.refused) return `${x.back} other parcels for this mobile number came back: they were not delivered.`;
    if (x.refused === x.back) return `${x.back} other parcels for this mobile number came back: all were refused at the door.`;
    return `${x.back} other parcels for this mobile number came back, ${x.refused} of them refused at the door.`;
  }

  /** Whether the shopper is to be called before it is packed, and has not said yes yet. */
  protected callDue(o: DispatchOrder): boolean {
    return o.status === 'CONFIRMED' && !!o.call && !o.call.saidYes;
  }

  /** "1 of 2 things back on the shelf." */
  protected shelved(o: DispatchOrder, b: ParcelBack): string {
    const all = o.lines.reduce((sum, l) => sum + l.quantity, 0);
    const fine = b.fine.reduce((sum, n) => sum + n, 0);
    return `${fine} of ${all} ${all === 1 ? 'thing' : 'things'} back on the shelf.`;
  }

  /** 0, 1, … up to n: how many of a thing can be fine. */
  protected upTo(n: number): number[] {
    return Array.from({ length: n + 1 }, (_, i) => i);
  }

  protected move(step: Exclude<Next, 'shipped'>): Promise<void> {
    return this.send(`/${step}`, {});
  }

  protected ship(event: Event): Promise<void> {
    const value = this.values(event);
    return this.send('/shipped', { courier: value('courier'), tracking: value('tracking'), link: value('link') || null });
  }

  /** What the shopper said on the phone: a yes lets it be packed, a no cancels it. */
  protected called(event: Event): Promise<void> {
    event.preventDefault();
    const chosen = (event.target as HTMLFormElement).querySelector<HTMLInputElement>('input[name="answer"]:checked');
    return this.send('/call', { yes: chosen ? chosen.value === 'yes' : null });
  }

  protected cancel(event: Event): Promise<void> {
    const value = this.values(event);
    return this.send('/cancel', { reason: value('reason') });
  }

  protected notDelivered(event: Event): Promise<void> {
    const value = this.values(event);
    const chosen = (event.target as HTMLFormElement).querySelector<HTMLInputElement>('input[name="why"]:checked');
    return this.send('/not-delivered', { reason: chosen?.value ?? null, words: value('words') || null });
  }

  protected checked(event: Event, o: DispatchOrder): Promise<void> {
    const value = this.values(event);
    return this.send('/back', { fine: o.lines.map((_, i) => Number(value(`fine-${i}`))), damage: value('damage') || null });
  }

  private values(event: Event): (name: string) => string {
    event.preventDefault();
    const f = (event.target as HTMLFormElement).elements;
    return (name) => ((f.namedItem(name) as HTMLInputElement | HTMLSelectElement | null)?.value ?? '').trim();
  }

  private async send(path: string, body: unknown): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.failed.set('');
    this.wrong.set({});
    try {
      this.moved.set(
        await this.server.send<DispatchOrder>('POST', `/api/admin/orders/${encodeURIComponent(this.number())}${path}`, body),
      );
    } catch (e) {
      const at = e instanceof Refused ? Object.entries(e.fields).filter(([name]) => FIELDS.includes(name)) : [];
      if (at.length) {
        // each mistake under its box, and the first of those boxes gets the focus
        this.wrong.set(Object.fromEntries(at));
        afterNextRender(
          { write: () => document.querySelector<HTMLElement>('.act [aria-invalid="true"]')?.focus() },
          { injector: this.injector },
        );
      } else {
        // it may have moved on meanwhile: say what went wrong, and show it as it is now
        this.failed.set(why(e));
        this.order.reload();
        this.moved.set(undefined);
      }
    } finally {
      this.busy.set(false);
    }
  }
}
