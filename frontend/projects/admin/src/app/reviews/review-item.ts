import { afterNextRender, Component, computed, inject, Injector, input, output } from '@angular/core';
import { type HideChoice, type Image, Messages, Photo, type StaffReview, Stars } from 'ui';

import { Area, Choice, type Option } from '../catalogue/fields';
import { FormState } from '../core/forms';
import { Refused, Server } from '../core/server';
import { when } from '../core/time';
import { STATE_NAMES } from './words';

/** As long as the server takes. */
const LONGEST = 2000;

/**
 * One review as who answers shoppers reads it: the stars, the words and the photos just as the shopper wrote them, and
 * what can be done. It shows, or it does not for one of the reasons the shop publishes: never for a low rating, and
 * nobody changes the words. The shop may answer under it. What comes back from the server takes its place; when the
 * shopper deleted it meanwhile, "gone" says so.
 */
@Component({
  selector: 'admin-review',
  imports: [Photo, Stars, Area, Choice],
  template: `
    @let r = review();
    <article class="panel" [attr.aria-labelledby]="'review-' + r.id">
      <div class="top">
        <h2 class="h" [id]="'review-' + r.id" tabindex="-1">{{ r.product || 'A product no longer sold' }}</h2>
        <span class="state" [attr.data-state]="r.state">{{ states[r.state] }}</span>
      </div>
      <p class="line">
        <ui-stars [stars]="r.stars" />
        @if (r.title) {
          <b>{{ r.title }}</b>
        }
      </p>
      @if (r.words) {
        <p class="words">{{ r.words }}</p>
      } @else {
        <p class="m">Only stars, no words.</p>
      }
      <p class="m small">{{ about() }}</p>
      @if (r.photos.length) {
        <ul class="photos" aria-label="Photos">
          @for (p of r.photos; track p.id) {
            <li>
              <a
                class="photo"
                [href]="large(p)"
                target="_blank"
                rel="noopener"
                [attr.aria-label]="'Photo ' + ($index + 1) + ' of ' + r.photos.length + ', large, in a new tab'"
              >
                <ui-photo [picture]="p" sizes="120px" [quiet]="true" />
              </a>
            </li>
          }
        </ul>
      }
      @if (checked(); as c) {
        <p class="m small">{{ c }}</p>
      }

      <div class="decide">
        @if (r.state !== 'SHOWN') {
          <form novalidate (submit)="show($event)">
            <button class="btn p" [disabled]="checking.busy()">Show it</button>
          </form>
        }
        <form class="hide" novalidate (submit)="hide($event)">
          <admin-choice
            label="Why it does not show"
            name="reason"
            [options]="reasons()"
            [value]="r.reason ?? ''"
            [error]="checking.at('reason')"
          />
          <button class="btn" [disabled]="checking.busy()">
            {{ r.state === 'HIDDEN' ? 'Change why' : 'Do not show it' }}
          </button>
        </form>
      </div>
      @if (checking.general(); as g) {
        <p class="err" role="alert">{{ g }}</p>
      }

      @if (r.answer) {
        <div class="answer">
          <p class="m small">{{ answered() }}</p>
          <p class="words">{{ r.answer }}</p>
        </div>
      }
      <details class="write" [open]="!!(answering.general() || answering.at('words'))">
        <summary class="lk">{{ r.answer ? 'Change the answer' : 'Answer under the review' }}</summary>
        <form class="grid" novalidate (submit)="answer($event)">
          <admin-area
            label="The answer, from the shop"
            name="words"
            [rows]="3"
            [maxlength]="LONGEST"
            [value]="r.answer"
            hint="Everybody reads it under the review, once the review shows. Empty, it takes the answer away."
            [error]="answering.at('words')"
          />
          @if (answering.general(); as g) {
            <p class="err" role="alert">{{ g }}</p>
          }
          <div><button class="btn" [disabled]="answering.busy()">Keep the answer</button></div>
        </form>
      </details>
    </article>
  `,
  styles: `
    article {
      display: grid;
      gap: 10px;
      align-content: start;
    }
    p,
    h2 {
      margin: 0;
    }
    .top {
      display: flex;
      flex-wrap: wrap;
      align-items: baseline;
      justify-content: space-between;
      gap: 4px 12px;
    }
    h2 {
      overflow-wrap: anywhere;
    }
    .state {
      padding: 0 8px;
      border: 1px solid var(--line);
      border-radius: var(--round);
      font-size: 14px;
      white-space: nowrap;
    }
    .state[data-state='WAITING'] {
      border-color: var(--pop);
      background: color-mix(in oklab, var(--pop) 14%, var(--s2));
    }
    .state[data-state='SHOWN'] {
      border-color: var(--acc);
      background: color-mix(in oklab, var(--acc) 12%, var(--s2));
    }
    .line {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 4px 10px;
      overflow-wrap: anywhere;
    }
    .words {
      white-space: pre-line;
      overflow-wrap: anywhere;
    }
    .small {
      font-size: 14px;
    }
    .photos {
      display: flex;
      flex-wrap: wrap;
      gap: 8px;
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .photo {
      display: block;
      width: 120px;
      border-radius: var(--radius);
    }
    .decide {
      display: flex;
      flex-wrap: wrap;
      align-items: end;
      gap: 12px 24px;
      padding-top: 10px;
      border-top: 1px solid var(--line);
    }
    .hide {
      display: flex;
      flex-wrap: wrap;
      align-items: end;
      gap: 8px 12px;
    }
    .hide admin-choice {
      flex: 1 1 280px;
      max-width: 520px;
    }
    .answer {
      display: grid;
      gap: 2px;
      padding: 8px 12px;
      border-radius: var(--radius);
      background: var(--s1);
    }
    .write summary {
      width: fit-content;
      cursor: pointer;
    }
    .grid {
      display: grid;
      gap: 8px;
      margin-top: 8px;
    }
  `,
})
export class ReviewItem {
  readonly review = input.required<StaffReview>();
  /** The only reasons there are not to show a review, as the shop publishes them. */
  readonly choices = input.required<readonly HideChoice[]>();
  /** The review as the server has it now, after a step, or read again. */
  readonly moved = output<StaffReview>();
  /** The shopper deleted it meanwhile. */
  readonly gone = output<void>();

  private readonly server = inject(Server);
  private readonly messages = inject(Messages);
  private readonly injector = inject(Injector);

  protected readonly states = STATE_NAMES;
  protected readonly when = when;
  protected readonly LONGEST = LONGEST;

  protected readonly checking = new FormState();
  protected readonly answering = new FormState();

  protected readonly reasons = computed<Option[]>(() => [
    { value: '', label: 'Choose why' },
    ...this.choices().map((c) => ({ value: c.reason, label: c.words })),
  ]);

  /** Who wrote it, what they bought, and when. */
  protected readonly about = computed(() => {
    const r = this.review();
    const bought = [r.colour, r.size && `size ${r.size}`].filter(Boolean).join(', ');
    const changed = r.changedAt !== r.writtenAt ? ` · Changed ${when(r.changedAt)}` : '';
    return `By ${r.name}${bought ? ` · Bought ${bought}` : ''} · Written ${when(r.writtenAt)}${changed}`;
  });

  /** When the shop answered, and who. */
  protected readonly answered = computed(() => {
    const r = this.review();
    return `Our answer${r.answeredAt ? `, ${when(r.answeredAt)}` : ''}${r.answeredBy ? `, by ${r.answeredBy}` : ''}`;
  });

  /** Who read it last, and what they decided. */
  protected readonly checked = computed(() => {
    const r = this.review();
    if (!r.checkedAt || r.state === 'WAITING') return '';
    const by = r.checkedBy ? `, by ${r.checkedBy}` : '';
    if (r.state === 'SHOWN') return `Shown ${when(r.checkedAt)}${by}.`;
    return `Not shown ${when(r.checkedAt)}${by}. Why, as the shopper reads it: ${r.reasonWords ?? ''}`;
  });

  protected large(photo: Image): string {
    return `/media/${photo.id}/${Math.max(...photo.widths)}.webp`;
  }

  protected async show(event: Event): Promise<void> {
    const done = await this.checking.send(event, () => this.step('show', { version: this.review().version }));
    if (done) this.decided('Shown on the page of the product.');
  }

  protected async hide(event: Event): Promise<void> {
    const done = await this.checking.send(event, (v) =>
      this.step('hide', { version: this.review().version, reason: v.text('reason') || null }),
    );
    if (done) this.decided('Not shown. The shopper reads why with their reviews.');
  }

  protected async answer(event: Event): Promise<void> {
    let kept = '';
    const done = await this.answering.send(event, async (v) => {
      kept = (await this.step('answer', { words: v.text('words') })).answer;
    });
    if (done) this.messages.say(kept ? 'The answer was kept.' : 'The answer was taken away.');
  }

  /** The button that was pressed may be gone, so the focus goes to the name of the product, above what changed. */
  private decided(said: string): void {
    this.messages.say(said);
    const id = `review-${this.review().id}`;
    afterNextRender({ write: () => document.getElementById(id)?.focus() }, { injector: this.injector });
  }

  private async step(path: string, body: object): Promise<StaffReview> {
    const at = `/api/admin/reviews/${this.review().id}/${path}`;
    try {
      const now = await this.server.send<StaffReview>('POST', at, body);
      this.moved.emit(now);
      return now;
    } catch (e) {
      if (e instanceof Refused && (e.status === 404 || e.fields['review'])) this.gone.emit();
      // the shopper changed it a moment ago: the new words show, to be read before anything else
      else if (e instanceof Refused && e.fields['version']) await this.again();
      throw e;
    }
  }

  private async again(): Promise<void> {
    try {
      this.moved.emit(await this.server.get<StaffReview>(`/api/admin/reviews/${this.review().id}`));
    } catch (e) {
      if (e instanceof Refused && e.status === 404) this.gone.emit();
    }
  }
}
