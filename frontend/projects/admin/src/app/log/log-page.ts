import { Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { LogEntry, Member, View } from 'ui';

import { Server, why } from '../core/server';
import { when } from '../core/time';

/** The server gives this many at a time. */
const PAGE = 50;

/** The words for what a change was about, where the server's own word is not one for people. */
const THINGS: Readonly<Record<string, string>> = { staff: 'staff account', seller: 'seller application' };

interface Ask {
  staff: string;
  subject: string;
  id: string;
}

/** Owners only: every change made on the admin website, who made it and when, newest first. */
@Component({
  selector: 'admin-log-page',
  imports: [RouterLink],
  template: `
    <div class="in page">
      <h1 class="d">Log</h1>
      <p class="m">Every change on the admin website: who made it and when, newest first. Nobody can change the log.</p>
      @if (thing(); as t) {
        <p class="row">
          Only the changes of one {{ t }}.
          <a class="lk" routerLink="/log">Show all changes</a>
        </p>
      }
      <div class="field whose">
        <label class="l" for="whose">Whose changes</label>
        <select id="whose" class="field-in" (change)="pick($event)">
          <option value="">Everybody</option>
          @for (p of people(); track p.id) {
            <option [value]="p.id">{{ p.name }}</option>
          }
        </select>
      </div>

      @if (entries().length) {
        <ol class="entries">
          @for (e of entries(); track e.id) {
            <li>
              <p class="m">
                <time [attr.datetime]="e.at">{{ when(e.at) }}</time><span aria-hidden="true"> · </span
                ><span class="unseen">, by </span>{{ e.staffName }}
              </p>
              <p>{{ e.sentence }}</p>
              @if (e.changes.length) {
                <dl class="changes">
                  @for (c of e.changes; track $index) {
                    <div>
                      <dt>{{ c.what }}</dt>
                      <dd>
                        <span class="unseen">from </span><span class="before">{{ c.before || 'nothing' }}</span
                        ><span aria-hidden="true"> → </span><span class="unseen"> to </span>{{ c.after || 'nothing' }}
                      </dd>
                    </div>
                  }
                </dl>
              }
            </li>
          }
        </ol>
      } @else if (!busy() && !trouble()) {
        <p>No changes yet.</p>
      }

      @if (trouble()) {
        <p class="err" role="alert">{{ trouble() }}</p>
        <div><button class="btn p" type="button" (click)="again()">Try again</button></div>
      } @else if (busy()) {
        <p class="m" role="status">Asking the server.</p>
      } @else if (more()) {
        <div><button class="btn" type="button" (click)="older()">Show older changes</button></div>
      }
    </div>
  `,
  styles: `
    .whose {
      width: min(100%, 320px);
    }
    .entries {
      display: grid;
      width: min(100%, 720px);
    }
    .entries > li {
      display: grid;
      gap: 4px;
      padding-block: 14px;
    }
    .entries > li + li {
      border-top: 1px solid var(--line);
    }
    .changes {
      display: grid;
      gap: 2px;
      font-size: 14px;
      line-height: 20px;
    }
    .changes div {
      display: flex;
      flex-wrap: wrap;
      gap: 0 8px;
    }
    .changes dt {
      font-weight: 600;
    }
    .changes dd {
      overflow-wrap: anywhere;
    }
    .before {
      color: var(--mut);
    }
  `,
})
export class LogPage {
  /** From the address, for the changes of one thing only: /log?subject=staff&id=4 */
  readonly subject = input<string>();
  readonly id = input<string>();

  private readonly server = inject(Server);

  protected readonly when = when;
  protected readonly people = signal<readonly Member[]>([]);
  protected readonly entries = signal<readonly LogEntry[]>([]);
  protected readonly more = signal(false);
  protected readonly busy = signal(false);
  protected readonly trouble = signal('');
  private readonly whose = signal('');
  /** Counts the questions, so that a late answer to an old one is dropped. */
  private asked = 0;
  /** Where the last question started: undefined for the newest changes. */
  private last?: number;

  protected readonly thing = computed(() => {
    const subject = this.subject();
    return subject && this.id() ? (THINGS[subject] ?? subject) : '';
  });
  private readonly ask = computed<Ask>(() => ({
    staff: this.whose(),
    subject: this.thing() ? (this.subject() ?? '') : '',
    id: this.thing() ? (this.id() ?? '') : '',
  }));

  constructor() {
    effect(() => {
      const ask = this.ask();
      untracked(() => void this.fetch(ask));
    });
    void this.server
      .get<View>('/api/admin/staff')
      .then((view) => this.people.set(view.people))
      .catch(() => undefined);
  }

  protected pick(event: Event): void {
    this.whose.set((event.target as HTMLSelectElement).value);
  }

  protected older(): void {
    void this.fetch(this.ask(), this.entries().at(-1)?.id);
  }

  protected again(): void {
    void this.fetch(this.ask(), this.last);
  }

  private async fetch(ask: Ask, before?: number): Promise<void> {
    const number = ++this.asked;
    this.last = before;
    this.busy.set(true);
    this.trouble.set('');
    const query = new URLSearchParams(Object.entries(ask).filter(([, value]) => value));
    if (before !== undefined) query.set('before', String(before));
    try {
      const found = await this.server.get<LogEntry[]>(`/api/admin/log${query.size ? `?${query}` : ''}`);
      if (number !== this.asked) return;
      this.entries.update((shown) => (before === undefined ? found : [...shown, ...found]));
      this.more.set(found.length === PAGE);
    } catch (e) {
      if (number !== this.asked) return;
      this.trouble.set(why(e));
      // what is shown would belong to the choice from before
      if (before === undefined) this.entries.set([]);
      this.more.set(false);
    } finally {
      if (number === this.asked) this.busy.set(false);
    }
  }
}
