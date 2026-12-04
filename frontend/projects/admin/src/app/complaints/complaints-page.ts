import { Component, computed, inject, input, linkedSignal, resource, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { ComplaintList, SentTexts } from 'ui';

import { pageNumber, Query } from '../catalogue/query';
import { count } from '../catalogue/words';
import { Field, FormState } from '../core/forms';
import { Server, why } from '../core/server';
import { when } from '../core/time';
import { ABOUT_NAMES, deadline, sentBy, sentCount, sentState, textName } from './words';

/**
 * The complaints of shoppers: the open ones with the nearest deadline first, as the working day starts with them, or
 * the closed ones, the last closed first. A complaint that waits too long says "Late"; one the shopper wrote to again
 * after an answer says "New message". Below, the texts of the last week to a mobile number, and the emails to the
 * address of its account, for "I never got it".
 */
@Component({
  selector: 'admin-complaints-page',
  imports: [RouterLink, Field],
  template: `
    <div class="in page">
      <h1 class="d">Complaints</h1>

      <nav class="steps" aria-label="Which complaints">
        <a
          class="btn s"
          [class.p]="!closed()"
          [routerLink]="[]"
          [queryParams]="{ which: null, page: null }"
          queryParamsHandling="merge"
          [attr.aria-current]="!closed() ? 'page' : null"
        >
          Open <span class="n">{{ shown()?.open ?? 0 }}</span>
        </a>
        <a
          class="btn s"
          [class.p]="closed()"
          [routerLink]="[]"
          [queryParams]="{ which: 'closed', page: null }"
          queryParamsHandling="merge"
          [attr.aria-current]="closed() ? 'page' : null"
        >
          Closed
        </a>
      </nav>

      <form class="find" role="search" novalidate (submit)="find($event)">
        <label class="l" for="complaints-q">Find a complaint by its number, an order number or a mobile number</label>
        <div class="row">
          <input id="complaints-q" class="field-in" name="q" type="search" autocomplete="off" [value]="q() ?? ''" />
          <button class="btn">Find</button>
        </div>
      </form>

      @if (list.error()) {
        <p class="err" role="alert">{{ trouble() }}</p>
        <div><button class="btn p" type="button" (click)="list.reload()">Try again</button></div>
      }
      @if (shown(); as l) {
        <p class="m" role="status">{{ said() }}</p>
        @if (l.late && !closed()) {
          <p class="warn"><span class="flag">{{ l.late }} late</span> Past the deadline: please answer these first.</p>
        }
        <ul class="lines" [class.old]="list.isLoading()" aria-label="Complaints">
          @for (c of l.lines; track c.number) {
            <li class="panel">
              <a class="lk number" [routerLink]="[c.number]">{{ c.number }}</a>
              <span>
                {{ about[c.about] }}{{ c.order ? ', order ' + c.order : '' }}
                @if (c.late) {
                  <span class="flag">Late</span>
                }
                @if (c.state === 'ANSWERED' && c.waiting) {
                  <span class="flag new">New message</span>
                }
              </span>
              <span class="m">{{ c.closedAt ? 'Closed ' + when(c.closedAt) : deadline(c) }}</span>
              <span class="m small">{{ c.phone }} · Made {{ when(c.madeAt) }}</span>
              <p class="first">{{ c.first }}</p>
            </li>
          }
        </ul>
        @if (l.pages > 1) {
          <nav class="pages" aria-label="Pages">
            @if (l.page > 1) {
              <a class="btn s" [routerLink]="[]" [queryParams]="{ page: l.page - 1 }" queryParamsHandling="merge">
                Previous page
              </a>
            }
            <span>Page {{ l.page }} of {{ l.pages }}</span>
            @if (l.page < l.pages) {
              <a class="btn s" [routerLink]="[]" [queryParams]="{ page: l.page + 1 }" queryParamsHandling="merge">
                Next page
              </a>
            }
          </nav>
        }
      } @else if (!list.error()) {
        <p class="m" role="status">Asking the server.</p>
      }

      <section class="panel texts" aria-labelledby="texts">
        <h2 class="h" id="texts">Texts and emails to a mobile number</h2>
        <p class="m">
          What the shop sent to a number in the last week, and by email to the address of its account, to answer "I
          never got it". Codes stay hidden.
        </p>
        <form class="look" novalidate (submit)="look($event)">
          <admin-field
            label="Mobile number"
            name="phone"
            type="tel"
            inputmode="tel"
            [maxlength]="20"
            [error]="looking.at('phone')"
          />
          <button class="btn" [disabled]="looking.busy()">Show what was sent</button>
        </form>
        @if (looking.general(); as g) {
          <p class="err" role="alert">{{ g }}</p>
        }
        @if (sent(); as s) {
          <p class="m" role="status">{{ sentSaid() }}</p>
          @if (s.texts.length) {
            <ul class="sent" aria-label="Texts and emails">
              @for (t of s.texts; track $index) {
                <li>
                  <span class="m small">{{ name(t.purpose) }} · {{ by(t) }} · {{ when(t.at) }}</span>
                  <span class="small" [class.m]="t.state !== 'NOT_SENT'" [class.err]="t.state === 'NOT_SENT'">{{
                    state(t)
                  }}</span>
                  <span class="body">{{ t.body }}</span>
                </li>
              }
            </ul>
          }
        }
      </section>
    </div>
  `,
  styles: `
    .steps,
    .pages {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 8px;
    }
    p {
      margin: 0;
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
    .lines li {
      display: grid;
      grid-template-columns: 7rem 1fr auto auto;
      gap: 4px 16px;
      align-items: baseline;
    }
    .first {
      grid-column: 2 / -1;
      overflow-wrap: anywhere;
      display: -webkit-box;
      -webkit-box-orient: vertical;
      -webkit-line-clamp: 2;
      line-clamp: 2;
      overflow: hidden;
    }
    .number {
      font-variant-numeric: tabular-nums;
      font-weight: 600;
    }
    .old {
      opacity: 0.6;
    }
    .warn {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 4px 8px;
    }
    /* past the deadline, or written to again: it stands out */
    .flag {
      display: inline-block;
      margin-left: 6px;
      padding: 0 8px;
      border: 1px solid var(--pop);
      border-radius: var(--round);
      background: color-mix(in oklab, var(--pop) 14%, var(--s2));
      font-size: 14px;
      white-space: nowrap;
    }
    .warn .flag {
      margin-left: 0;
    }
    .flag.new {
      border-color: var(--acc);
      background: color-mix(in oklab, var(--acc) 12%, var(--s2));
    }
    .texts {
      display: grid;
      gap: 12px;
      align-content: start;
      max-width: 760px;
      margin-top: 16px;
    }
    .look {
      display: flex;
      flex-wrap: wrap;
      align-items: end;
      gap: 8px 12px;
    }
    .look admin-field {
      flex: 1 1 240px;
      max-width: 320px;
    }
    .sent {
      display: grid;
      gap: 8px;
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .sent li {
      display: grid;
      gap: 2px;
      padding: 8px 12px;
      border-radius: var(--radius);
      border: 1px solid var(--line);
    }
    .body {
      overflow-wrap: anywhere;
    }
    @media (max-width: 860px) {
      .lines li {
        grid-template-columns: 1fr;
      }
      .first {
        grid-column: auto;
      }
    }
  `,
})
export class ComplaintsPage {
  /** From the address: /complaints?which=closed&q=98765&page=2. */
  readonly which = input<string>();
  readonly q = input<string>();
  readonly page = input<string>();

  private readonly server = inject(Server);
  private readonly query = new Query();

  protected readonly about = ABOUT_NAMES;
  protected readonly when = when;
  protected readonly deadline = deadline;
  protected readonly name = textName;
  protected readonly by = sentBy;
  protected readonly state = sentState;

  protected readonly closed = computed(() => this.which() === 'closed');
  protected readonly list = resource({
    params: () => ({ closed: this.closed(), q: (this.q() ?? '').trim(), page: pageNumber(this.page()) }),
    loader: ({ params }) => {
      const asked = new URLSearchParams({ closed: String(params.closed), q: params.q, page: String(params.page) });
      return this.server.get<ComplaintList>(`/api/admin/complaints?${asked}`);
    },
  });
  protected readonly shown = linkedSignal<ComplaintList | undefined, ComplaintList | undefined>({
    source: () => (this.list.hasValue() ? this.list.value() : undefined),
    computation: (now, before) => now ?? before?.value,
  });
  protected readonly trouble = computed(() => why(this.list.error()));
  protected readonly said = computed(() => {
    const l = this.shown();
    if (!l) return '';
    if (!l.total) {
      if ((this.q() ?? '').trim()) return 'Nothing found. Please try other words.';
      return this.closed() ? 'No closed complaints yet.' : 'No open complaints now.';
    }
    return `${count(l.total, this.closed() ? 'closed complaint' : 'open complaint')}.`;
  });

  /** The texts and emails of the last week to a number, once asked for. */
  protected readonly looking = new FormState();
  protected readonly sent = signal<SentTexts | undefined>(undefined);
  protected readonly sentSaid = computed(() => {
    const s = this.sent();
    if (!s) return '';
    return `${sentCount(s.texts)} to ${s.phone} in the last week.`;
  });

  protected find(event: Event): void {
    event.preventDefault();
    const words = (event.target as HTMLFormElement).elements.namedItem('q') as HTMLInputElement;
    void this.query.set({ q: words.value.trim() || null, page: null }, words);
  }

  protected look(event: Event): Promise<boolean> {
    this.sent.set(undefined);
    return this.looking.send(event, async (v) => {
      const asked = new URLSearchParams({ phone: v.text('phone') });
      this.sent.set(await this.server.get<SentTexts>(`/api/admin/complaints/texts?${asked}`));
    });
  }
}
