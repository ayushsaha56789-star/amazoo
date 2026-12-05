import { Component, computed, inject, input, linkedSignal, resource } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { ReviewQueue, StaffReview } from 'ui';

import { pageNumber } from '../catalogue/query';
import { count } from '../catalogue/words';
import { Server, why } from '../core/server';
import { ReviewItem } from './review-item';

type State = StaffReview['state'];

/** The three lists, as the address asks for them: /reviews, /reviews?which=shown, /reviews?which=hidden. */
const TABS: readonly { state: State; which: string | null; label: string }[] = [
  { state: 'WAITING', which: null, label: 'Waiting' },
  { state: 'SHOWN', which: 'shown', label: 'Shown' },
  { state: 'HIDDEN', which: 'hidden', label: 'Not shown' },
];

/**
 * Reviews from buyers. Every new or changed review waits here, the longest waiting first, until somebody has read it:
 * then it shows, or it does not for one of the reasons the shop publishes. A review that was decided stays in its
 * place, as it is now, until the list is read again; the number of the waiting ones follows at once.
 */
@Component({
  selector: 'admin-reviews-page',
  imports: [RouterLink, ReviewItem],
  template: `
    <div class="in page">
      <h1 class="d">Reviews</h1>
      <p class="m rule">
        Read every review before it shows. Show it, or do not show it for one of the reasons the shop publishes: never
        because of a low rating, and nobody changes the words. Who wrote it reads why on their own page.
      </p>

      <nav class="steps" aria-label="Which reviews">
        @for (t of tabs; track t.state) {
          <a
            class="btn s"
            [class.p]="state() === t.state"
            [routerLink]="[]"
            [queryParams]="{ which: t.which, page: null }"
            queryParamsHandling="merge"
            [attr.aria-current]="state() === t.state ? 'page' : null"
          >
            {{ t.label }}
            @if (t.state === 'WAITING' && shown()) {
              <span class="n">{{ waiting() }}</span>
            }
          </a>
        }
      </nav>

      @if (list.error()) {
        <p class="err" role="alert">{{ trouble() }}</p>
        <div><button class="btn p" type="button" (click)="list.reload()">Try again</button></div>
      }
      @if (shown(); as l) {
        <div class="said">
          <p class="m" role="status">{{ said() }}</p>
          @if (moved().size) {
            <button class="btn s" type="button" [disabled]="list.isLoading()" (click)="list.reload()">
              Read the list again
            </button>
          }
        </div>
        <ol class="lines" [class.old]="list.isLoading()" aria-label="Reviews">
          @for (r of l.reviews; track r.id) {
            @let now = moved().get(r.id);
            <li>
              @if (now === null) {
                <p class="panel m">The review of {{ r.product }} by {{ r.name }} was deleted by its shopper.</p>
              } @else {
                <admin-review
                  [review]="now ?? r"
                  [choices]="l.reasons"
                  (moved)="move(r.id, $event)"
                  (gone)="move(r.id, null)"
                />
              }
            </li>
          }
        </ol>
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
    </div>
  `,
  styles: `
    .steps,
    .pages,
    .said {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 8px 12px;
    }
    p {
      margin: 0;
    }
    .rule {
      max-width: 760px;
    }
    .lines {
      display: grid;
      gap: 16px;
      max-width: 860px;
      margin: 0;
      padding: 0;
      list-style: none;
      transition: opacity var(--t-fade) var(--ease);
    }
    .old {
      opacity: 0.6;
    }
  `,
})
export class ReviewsPage {
  /** From the address: /reviews?which=hidden&page=2. */
  readonly which = input<string>();
  readonly page = input<string>();

  private readonly server = inject(Server);

  protected readonly tabs = TABS;

  protected readonly state = computed<State>(() =>
    this.which() === 'shown' ? 'SHOWN' : this.which() === 'hidden' ? 'HIDDEN' : 'WAITING',
  );
  protected readonly list = resource({
    params: () => ({ state: this.state(), page: pageNumber(this.page()) }),
    loader: ({ params }) => {
      const asked = new URLSearchParams({ state: params.state, page: String(params.page) });
      return this.server.get<ReviewQueue>(`/api/admin/reviews?${asked}`);
    },
  });
  /** The list as loaded last: it stays while the next one loads. */
  protected readonly shown = linkedSignal<ReviewQueue | undefined, ReviewQueue | undefined>({
    source: () => (this.list.hasValue() ? this.list.value() : undefined),
    computation: (now, before) => now ?? before?.value,
  });
  /** What was done here since the list was loaded: each review as it is now, or null when its shopper deleted it. */
  protected readonly moved = linkedSignal<ReviewQueue | undefined, ReadonlyMap<number, StaffReview | null>>({
    source: () => this.shown(),
    computation: () => new Map(),
  });
  protected readonly trouble = computed(() => why(this.list.error()));

  /** How many wait of all: as loaded, less those decided here since, more those changed by their shoppers meanwhile. */
  protected readonly waiting = computed(() => {
    const l = this.shown();
    if (!l) return 0;
    let left = l.waiting;
    const moved = this.moved();
    for (const r of l.reviews) {
      const now = moved.get(r.id);
      if (now === undefined) continue;
      left += Number(now?.state === 'WAITING') - Number(r.state === 'WAITING');
    }
    return Math.max(0, left);
  });

  protected readonly said = computed(() => {
    const l = this.shown();
    if (!l) return '';
    switch (l.state) {
      case 'WAITING': {
        const left = this.waiting();
        return left
          ? `${count(left, 'review waits', 'reviews wait')}: the longest waiting first.`
          : 'No reviews wait now.';
      }
      case 'SHOWN':
        return l.total
          ? `${count(l.total, 'review is shown', 'reviews are shown')}: the latest read first.`
          : 'No reviews are shown yet.';
      case 'HIDDEN':
        return l.total
          ? `${count(l.total, 'review is not shown', 'reviews are not shown')}: the latest read first.`
          : 'No reviews were kept from showing.';
    }
  });

  protected move(id: number, now: StaffReview | null): void {
    this.moved.update((before) => new Map(before).set(id, now));
  }
}
