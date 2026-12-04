import { Component, computed, inject, input, linkedSignal, resource } from '@angular/core';
import { RouterLink } from '@angular/router';
import { type ComplaintFile, Messages } from 'ui';

import { FormState } from '../core/forms';
import { Server, why } from '../core/server';
import { Staff } from '../core/staff';
import { when } from '../core/time';
import { STEP_NAMES } from '../orders/steps';
import { ABOUT_NAMES, sentBy, sentState, STATE_NAMES, textName } from './words';

/** As long as the server takes. */
const LONGEST = 2000;

/**
 * One complaint: its deadlines, everything that was written, the order it is about, and the texts of the last week to
 * the shopper's phone, with the emails to the address of their account. Who answers writes the answer here, and closes it with what was done; the shopper reads each
 * with the complaint, and a text says it is there. The shopper sees the shop as one: who answered stays here.
 */
@Component({
  selector: 'admin-complaint-page',
  imports: [RouterLink],
  template: `
    <div class="in page">
      <a class="lk" routerLink="..">All complaints</a>
      <h1 class="d">Complaint {{ shown()?.number ?? number() }}</h1>
      @if (file.error()) {
        <p class="err" role="alert">{{ trouble() }}</p>
        <div><button class="btn p" type="button" (click)="file.reload()">Try again</button></div>
      }
      @if (shown(); as c) {
        <p class="state">
          <b>{{ states[c.state] }}</b>
          @if (c.late) {
            <span class="flag">Late</span>
          }
          @if (c.state === 'ANSWERED' && c.waiting) {
            <span class="flag new">New message</span>
          }
        </p>

        <section class="panel" aria-labelledby="facts">
          <h2 class="h" id="facts">The complaint</h2>
          <dl class="facts">
            <div>
              <dt>About</dt>
              <dd>{{ about[c.about] }}</dd>
            </div>
            <div>
              <dt>Mobile number</dt>
              <dd>{{ c.phone }}</dd>
            </div>
            <div>
              <dt>Made</dt>
              <dd>{{ when(c.madeAt) }}</dd>
            </div>
            <div>
              <dt>First answer</dt>
              <dd>
                @if (c.answeredAt; as at) {
                  given {{ when(at) }}
                } @else {
                  by {{ when(c.answerBy) }}
                }
              </dd>
            </div>
            <div>
              <dt>Resolved</dt>
              <dd>
                @if (c.closedAt; as at) {
                  {{ when(at) }}{{ c.closedBy ? ', by ' + c.closedBy : '' }}
                } @else {
                  by {{ when(c.resolveBy) }}
                }
              </dd>
            </div>
          </dl>
        </section>

        <section class="panel" aria-labelledby="written">
          <h2 class="h" id="written">What was written</h2>
          <ol class="notes">
            @for (n of c.notes; track $index) {
              <li [class.shop]="n.fromShop">
                <p class="m small">{{ n.fromShop ? (n.by ?? 'The shop') : 'The shopper' }} · {{ when(n.at) }}</p>
                <p class="body">{{ n.body }}</p>
              </li>
            }
          </ol>
        </section>

        @if (c.state !== 'CLOSED') {
          <section class="panel act" aria-labelledby="answer">
            <h2 class="h" id="answer">Answer</h2>
            <form class="grid" novalidate (submit)="answer($event)">
              <label class="l" for="answer-words">
                Your answer. The shopper reads it with the complaint, from the shop, and gets a text that it is there.
              </label>
              <textarea
                id="answer-words"
                class="field-in words"
                name="words"
                rows="4"
                [attr.maxlength]="LONGEST"
                [attr.aria-invalid]="answering.at('words') ? true : null"
                aria-describedby="answer-said"
              ></textarea>
              <p class="err said" id="answer-said">{{ answering.at('words') }}</p>
              @if (answering.general(); as g) {
                <p class="err" role="alert">{{ g }}</p>
              }
              <div><button class="btn p" [disabled]="answering.busy()">Send the answer</button></div>
            </form>

            <form class="grid close" novalidate (submit)="close($event)">
              <label class="l" for="close-words">
                Put right? Write what was done, then close it. The shopper reads this too, and gets a text.
              </label>
              <textarea
                id="close-words"
                class="field-in words"
                name="words"
                rows="3"
                [attr.maxlength]="LONGEST"
                [attr.aria-invalid]="closing.at('words') ? true : null"
                aria-describedby="close-said"
              ></textarea>
              <p class="err said" id="close-said">{{ closing.at('words') }}</p>
              @if (closing.general(); as g) {
                <p class="err" role="alert">{{ g }}</p>
              }
              <div><button class="btn" [disabled]="closing.busy()">Close the complaint</button></div>
            </form>
          </section>
        }

        @if (c.order; as o) {
          <section class="panel" aria-labelledby="order">
            <h2 class="h" id="order">The order</h2>
            <dl class="facts">
              <div>
                <dt>Number</dt>
                <dd>
                  @if (packs()) {
                    <a class="lk" [routerLink]="['/orders', o.number]">{{ o.number }}</a>
                  } @else {
                    {{ o.number }}
                  }
                </dd>
              </div>
              <div>
                <dt>Where it is</dt>
                <dd>{{ steps[o.status] ?? o.status }}</dd>
              </div>
              <div>
                <dt>Placed</dt>
                <dd>{{ when(o.placedAt) }}</dd>
              </div>
              <div>
                <dt>To arrive</dt>
                <dd>{{ o.arrivesOn }}</dd>
              </div>
              <div>
                <dt>Total</dt>
                <dd>{{ o.total }}</dd>
              </div>
              @if (o.tracking) {
                <div>
                  <dt>Parcel</dt>
                  <dd>
                    {{ o.courier }}, number {{ o.tracking }}
                    @if (o.link) {
                      · <a class="lk" [href]="o.link" target="_blank" rel="noopener">Follow it</a>
                    }
                  </dd>
                </div>
              }
            </dl>
          </section>
        }

        <section class="panel" aria-labelledby="texts">
          <h2 class="h" id="texts">Texts and emails to {{ c.phone }} in the last week</h2>
          @if (c.texts.length) {
            <ul class="sent">
              @for (t of c.texts; track $index) {
                <li>
                  <span class="m small">{{ name(t.purpose) }} · {{ by(t) }} · {{ when(t.at) }}</span>
                  <span class="small" [class.m]="t.state !== 'NOT_SENT'" [class.err]="t.state === 'NOT_SENT'">{{
                    state(t)
                  }}</span>
                  <span class="body">{{ t.body }}</span>
                </li>
              }
            </ul>
          } @else {
            <p class="m">None.</p>
          }
        </section>
      } @else if (!file.error()) {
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
    .state {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 4px 8px;
    }
    .flag {
      display: inline-block;
      padding: 0 8px;
      border: 1px solid var(--pop);
      border-radius: var(--round);
      background: color-mix(in oklab, var(--pop) 14%, var(--s2));
      font-size: 14px;
      white-space: nowrap;
    }
    .flag.new {
      border-color: var(--acc);
      background: color-mix(in oklab, var(--acc) 12%, var(--s2));
    }
    .facts {
      display: grid;
      gap: 6px;
      margin: 0;
    }
    .facts div {
      display: grid;
      grid-template-columns: 9rem 1fr;
      gap: 0 16px;
      align-items: baseline;
    }
    dt {
      color: var(--mut);
    }
    dd {
      margin: 0;
      overflow-wrap: anywhere;
    }
    .notes,
    .sent {
      display: grid;
      gap: 8px;
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .notes li,
    .sent li {
      display: grid;
      gap: 2px;
      padding: 8px 12px;
      border-radius: var(--radius);
      border: 1px solid var(--line);
    }
    .notes li.shop {
      background: var(--s1);
      border-color: transparent;
    }
    .body {
      white-space: pre-line;
      overflow-wrap: anywhere;
    }
    .grid {
      display: grid;
      gap: 6px;
    }
    .words {
      height: auto;
      min-height: 96px;
      padding: 10px 12px;
      resize: vertical;
      font: inherit;
    }
    .said:empty {
      display: none;
    }
    .close {
      margin-top: 20px;
    }
    @media (max-width: 560px) {
      .facts div {
        grid-template-columns: 1fr;
      }
    }
  `,
})
export class ComplaintPage {
  /** From the address: /complaints/C-123456. */
  readonly number = input.required<string>();

  private readonly server = inject(Server);
  private readonly messages = inject(Messages);
  private readonly staff = inject(Staff);

  protected readonly about = ABOUT_NAMES;
  protected readonly states = STATE_NAMES;
  protected readonly steps = STEP_NAMES;
  protected readonly when = when;
  protected readonly name = textName;
  protected readonly by = sentBy;
  protected readonly state = sentState;
  protected readonly LONGEST = LONGEST;
  /** The orders are for who packs: the others see the number without the link. */
  protected readonly packs = computed(() => this.staff.may('PACKING'));

  protected readonly answering = new FormState();
  protected readonly closing = new FormState();

  protected readonly file = resource({
    params: () => this.number(),
    loader: ({ params }) => this.server.get<ComplaintFile>(`/api/admin/complaints/${encodeURIComponent(params)}`),
  });
  /**
   * The answer of the last step, or else the complaint as loaded. Another complaint in the address starts afresh, and
   * so does the complaint loaded again.
   */
  private readonly moved = linkedSignal<unknown, ComplaintFile | undefined>({
    source: () => [this.number(), this.file.hasValue() ? this.file.value() : undefined],
    computation: () => undefined,
  });
  protected readonly shown = computed(() => this.moved() ?? (this.file.hasValue() ? this.file.value() : undefined));
  protected readonly trouble = computed(() => why(this.file.error()));

  protected async answer(event: Event): Promise<void> {
    const form = event.target as HTMLFormElement;
    const done = await this.answering.send(event, async (v) => this.step('/answer', v.text('words')));
    if (done) {
      form.reset();
      this.messages.say('Answered. The shopper gets a text.');
    }
  }

  protected async close(event: Event): Promise<void> {
    const done = await this.closing.send(event, async (v) => this.step('/close', v.text('words')));
    if (done) this.messages.say('Closed. The shopper gets a text.');
  }

  private async step(path: string, words: string): Promise<void> {
    const at = `/api/admin/complaints/${encodeURIComponent(this.number())}${path}`;
    try {
      this.moved.set(await this.server.send<ComplaintFile>('POST', at, { words }));
    } catch (e) {
      // it may have moved on meanwhile, closed by somebody else: it is shown as it is now
      this.file.reload();
      throw e;
    }
  }
}
