import { Component, computed, inject, input, resource, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { DispatchOrder } from 'ui';

import { about, Server, why } from '../core/server';
import { when } from '../core/time';
import { STEP_NAMES } from './steps';

type Next = 'packed' | 'shipped' | 'out' | 'delivered';

/** One order: what to pack, where it goes, and the one button for its next step. */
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
        <p class="state"><b>{{ names[o.status] }}</b> · {{ o.total }} to collect in cash</p>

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
              <button class="btn p" type="button" [disabled]="busy()" (click)="move('packed')">Mark as packed</button>
            }
            @case ('PACKED') {
              <form class="grid" novalidate (submit)="ship($event)">
                <label class="l" for="courier">Courier</label>
                <input id="courier" class="field-in" name="courier" value="Shiprocket" />
                <label class="l" for="tracking">Parcel number (AWB)</label>
                <input id="tracking" class="field-in" name="tracking" autocomplete="off" />
                <label class="l" for="link">Link to follow it (if there is one)</label>
                <input id="link" class="field-in" name="link" type="url" placeholder="https://" />
                @if (wrong(); as w) {
                  <p class="err" role="alert">{{ w }}</p>
                }
                <button class="btn p" [disabled]="busy()">Handed to the courier</button>
              </form>
            }
            @case ('SHIPPED') {
              <button class="btn p" type="button" [disabled]="busy()" (click)="move('out')">Out for delivery</button>
            }
            @case ('OUT') {
              <button class="btn p" type="button" [disabled]="busy()" (click)="move('delivered')">
                Delivered, cash collected
              </button>
            }
            @default {
              <p class="m">Nothing more to do.</p>
            }
          }
          @if (o.status === 'CONFIRMED' || o.status === 'PACKED') {
            <form class="grid cancel" novalidate (submit)="cancel($event)">
              <label class="l" for="reason">Cancel it? Write why: the shopper reads this in a text.</label>
              <input id="reason" class="field-in" name="reason" maxlength="300" autocomplete="off" />
              @if (wrongReason(); as w) {
                <p class="err" role="alert">{{ w }}</p>
              }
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
    .cancel {
      margin-top: 24px;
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

  protected readonly names = STEP_NAMES;
  protected readonly when = when;
  protected readonly busy = signal(false);
  protected readonly failed = signal('');
  protected readonly wrong = signal('');
  protected readonly wrongReason = signal('');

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

  protected move(step: Exclude<Next, 'shipped'>): Promise<void> {
    return this.send(`/${step}`, {});
  }

  protected ship(event: Event): Promise<void> {
    event.preventDefault();
    const f = (event.target as HTMLFormElement).elements;
    const value = (name: string) => (f.namedItem(name) as HTMLInputElement).value.trim();
    return this.send('/shipped', { courier: value('courier'), tracking: value('tracking'), link: value('link') || null });
  }

  protected cancel(event: Event): Promise<void> {
    event.preventDefault();
    const reason = ((event.target as HTMLFormElement).elements.namedItem('reason') as HTMLInputElement).value.trim();
    return this.send('/cancel', { reason });
  }

  private async send(path: string, body: unknown): Promise<void> {
    this.busy.set(true);
    this.failed.set('');
    this.wrong.set('');
    this.wrongReason.set('');
    try {
      this.moved.set(
        await this.server.send<DispatchOrder>('POST', `/api/admin/orders/${encodeURIComponent(this.number())}${path}`, body),
      );
    } catch (e) {
      const field =
        about(e, 'courier') || about(e, 'tracking') || about(e, 'link');
      const reason = about(e, 'reason');
      if (field) this.wrong.set(field);
      else if (reason) this.wrongReason.set(reason);
      else this.failed.set(why(e));
      this.order.reload();
      this.moved.set(undefined);
    } finally {
      this.busy.set(false);
    }
  }
}
