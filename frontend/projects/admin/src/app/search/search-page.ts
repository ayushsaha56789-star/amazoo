import { afterNextRender, Component, computed, inject, Injector, resource, signal } from '@angular/core';
import type { MissedSearch, Understood, WordKind, WordLine, WordsPage } from 'ui';
import { Messages } from 'ui';

import { count, listed } from '../catalogue/words';
import { Server, why } from '../core/server';
import { Staff } from '../core/staff';
import { when } from '../core/time';
import { WordForm, type WordStart } from './word-form';

/**
 * How the shop search reads what shoppers type: try it with some words, see the searches that found nothing, and teach
 * it new words, such as other words for a product, a colour in Hindi, or small words to leave out.
 */
@Component({
  selector: 'admin-search-page',
  imports: [WordForm],
  template: `
    <div class="in page">
      <h1 class="d">Search</h1>

      <section class="part" aria-labelledby="try-h">
        <h2 class="h" id="try-h">Try the search</h2>
        <p class="m">See what the shop understands from some words, the way a shopper would type them.</p>
        <form class="find" role="search" novalidate (submit)="tryIt($event)">
          <label class="l" for="try-q">Words to try</label>
          <div class="row">
            <input id="try-q" class="field-in" name="q" type="search" autocomplete="off" [value]="trying()" />
            <button class="btn">Try</button>
          </div>
        </form>
        <div aria-live="polite">
          @if (understood.error()) {
            <p class="err">{{ tryTrouble() }}</p>
          } @else if (understood.hasValue()) {
            @let u = understood.value();
            <div class="panel result">
              @if (u.chips.length) {
                <p>Understood:</p>
                <ul class="said" aria-label="Understood">
                  @for (c of u.chips; track $index) {
                    <li>{{ c }}</li>
                  }
                </ul>
              }
              @if (u.repairs.length) {
                <p>Corrected: {{ listed(u.repairs) }}</p>
              }
              @if (u.leftOut.length) {
                <p>Not understood: <strong>{{ listed(u.leftOut) }}</strong></p>
              }
              <p>{{ finds(u) }}</p>
              @if (u.products.length) {
                <ol class="names" aria-label="The first products it shows">
                  @for (p of u.products; track $index) {
                    <li>{{ p }}</li>
                  }
                </ol>
              }
              @if (u.leftOut.length && mayChange()) {
                <div>
                  <button class="btn s" type="button" (click)="teach({ kind: 'word', words: u.leftOut.join(', ') })">
                    Teach the search these words
                  </button>
                </div>
              }
            </div>
          } @else if (understood.isLoading()) {
            <p class="m">Asking the server.</p>
          }
        </div>
      </section>

      <section class="part" aria-labelledby="missed-h">
        <h2 class="h" id="missed-h" tabindex="-1">Searches that found nothing</h2>
        <p class="m">What shoppers looked for in vain, or only partly found. Teach the search the words it missed.</p>
        @if (missedTrouble(); as said) {
          <p class="err" role="alert">{{ said }}</p>
        } @else if (missed(); as all) {
          <ul class="lines">
            @for (m of all; track m.words) {
              <li class="panel">
                <p class="what">
                  <strong>“{{ m.words }}”</strong>
                  <span class="m">{{ times(m) }}</span>
                  @if (m.leftOut) {
                    <span>Not understood: {{ m.leftOut }}</span>
                  }
                </p>
                <div class="row">
                  <!-- the name says which search; a hidden part after the word would add a space before the colon -->
                  <button class="btn s" type="button" [attr.aria-label]="'Try it: ' + m.words" (click)="tryAgain(m.words)">
                    Try it
                  </button>
                  @if (mayChange()) {
                    <button
                      class="btn s"
                      type="button"
                      [attr.aria-label]="'Teach the search: ' + m.words"
                      (click)="teach({ kind: 'word', words: m.leftOut || m.words })"
                    >
                      Teach the search
                    </button>
                    <button
                      class="btn s"
                      type="button"
                      [attr.aria-label]="'Done: ' + m.words"
                      [disabled]="busy()"
                      (click)="done(m)"
                    >
                      Done
                    </button>
                  }
                </div>
                @if (problem()?.at === 'missed ' + m.words) {
                  <p class="err" role="alert">{{ problem()?.text }}</p>
                }
              </li>
            } @empty {
              <li class="m">None at the moment.</li>
            }
          </ul>
        } @else {
          <p class="m" role="status">Asking the server.</p>
        }
      </section>

      <section class="part" aria-labelledby="words-h">
        <h2 class="h" id="words-h" tabindex="-1">Words the search knows</h2>
        <p class="m">
          The search already knows every word on the products. Here are the other words it understands, and what they
          mean.
        </p>
        @if (wordsTrouble(); as said) {
          <p class="err" role="alert">{{ said }}</p>
        } @else if (words(); as w) {
          @if (mayChange()) {
            @if (adding(); as start) {
              <div class="panel" id="teach">
                <h3 class="sub">New words</h3>
                <admin-word-form
                  [kinds]="w.kinds"
                  [start]="start"
                  (saved)="added($event)"
                  (cancel)="stopAdding()"
                />
              </div>
            } @else {
              <div>
                <button class="btn p" type="button" id="teach-new" (click)="teach({ kind: 'word', words: '' })">
                  Teach the search new words
                </button>
              </div>
            }
          }
          @for (k of w.kinds; track k.code) {
            <section class="kind" [attr.aria-labelledby]="'kind-' + k.code">
              <h3 class="sub" [id]="'kind-' + k.code">{{ k.name }}</h3>
              <p class="m">{{ k.help }}</p>
              <ul class="lines">
                @for (l of linesOf(w, k); track l.id) {
                  <li class="panel">
                    @if (changing() === l.id) {
                      <admin-word-form
                        [kinds]="w.kinds"
                        [line]="l"
                        (saved)="changed($event, l)"
                        (cancel)="stopChanging(l)"
                      />
                    } @else if (removing() === l.id) {
                      <p>Should the search forget <strong>{{ l.words.join(', ') }}</strong>?</p>
                      <div class="row">
                        <button class="btn p s" type="button" id="sure" [disabled]="busy()" (click)="remove(l)">
                          Yes, forget them
                        </button>
                        <button class="btn s" type="button" (click)="keep(l)">Keep them</button>
                      </div>
                    } @else {
                      <p class="what">
                        <span>{{ l.words.join(', ') }}</span>
                        @if (k.value) {
                          <span>means <strong>{{ l.value }}</strong></span>
                        }
                        @if (k.label && l.label) {
                          <span class="m">chip “{{ l.label }}”</span>
                        }
                      </p>
                      @if (mayChange()) {
                        <div class="row">
                          <button
                            class="btn s"
                            type="button"
                            [id]="'change-' + l.id"
                            [attr.aria-label]="'Change: ' + l.words.join(', ')"
                            (click)="startChanging(l)"
                          >
                            Change
                          </button>
                          <button
                            class="btn s"
                            type="button"
                            [id]="'forget-' + l.id"
                            [attr.aria-label]="'Remove: ' + l.words.join(', ')"
                            (click)="startRemoving(l)"
                          >
                            Remove
                          </button>
                        </div>
                      }
                    }
                    @if (problem()?.at === 'line ' + l.id) {
                      <p class="err" role="alert">{{ problem()?.text }}</p>
                    }
                  </li>
                } @empty {
                  <li class="m">None yet.</li>
                }
              </ul>
            </section>
          }
        } @else {
          <p class="m" role="status">Asking the server.</p>
        }
      </section>
    </div>
  `,
  styles: `
    .part {
      display: grid;
      gap: 12px;
      align-content: start;
    }
    .part + .part {
      margin-top: 24px;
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
    .result {
      display: grid;
      gap: 8px;
    }
    .said {
      display: flex;
      flex-wrap: wrap;
      gap: 8px;
      padding: 0;
      list-style: none;
    }
    .said li {
      padding: 2px 12px;
      border: 1px solid var(--bold);
      border-radius: 999px;
    }
    .names {
      margin: 0;
      padding-left: 24px;
    }
    .lines {
      display: grid;
      gap: 8px;
      padding: 0;
      list-style: none;
    }
    .lines > li {
      display: grid;
      gap: 8px;
    }
    .what {
      display: flex;
      flex-wrap: wrap;
      align-items: baseline;
      gap: 2px 12px;
    }
    .kind {
      display: grid;
      gap: 4px;
      margin-top: 8px;
    }
    .sub {
      font-size: 18px;
      font-weight: 600;
      line-height: 26px;
    }
    #teach {
      display: grid;
      gap: 8px;
    }
  `,
})
export class SearchPage {
  private readonly server = inject(Server);
  private readonly staff = inject(Staff);
  private readonly messages = inject(Messages);
  private readonly injector = inject(Injector);

  protected readonly listed = listed;
  protected readonly mayChange = computed(() => this.staff.may('PRODUCTS'));

  /** The words being tried, and how often: the same words again ask again, as the word list may have changed. */
  protected readonly trying = signal('');
  private readonly tries = signal(0);
  protected readonly understood = resource({
    params: () => (this.trying() ? { q: this.trying(), n: this.tries() } : undefined),
    loader: ({ params }) =>
      this.server.get<Understood>(`/api/admin/words/try?${new URLSearchParams({ q: params.q })}`),
  });
  protected readonly tryTrouble = computed(() => why(this.understood.error()));

  protected readonly missed = signal<MissedSearch[] | null>(null);
  protected readonly missedTrouble = signal('');
  protected readonly words = signal<WordsPage | null>(null);
  protected readonly wordsTrouble = signal('');

  protected readonly busy = signal(false);
  /** A new line of the word list being written, with what it started with. */
  protected readonly adding = signal<WordStart | null>(null);
  protected readonly changing = signal(0);
  protected readonly removing = signal(0);
  /** What went wrong with the last change, at the line or search it was made to. */
  protected readonly problem = signal<{ at: string; text: string } | null>(null);

  constructor() {
    void this.load();
  }

  protected linesOf(page: WordsPage, kind: WordKind): WordLine[] {
    return page.lines.filter((l) => l.kind === kind.code);
  }

  protected finds(u: Understood): string {
    if (u.meaning) {
      const shows = count(u.total, 'product');
      return `The words alone do not find it all. By what the whole search means, it shows ${shows}.`;
    }
    if (u.near) return `Nothing fits all of it. The shop shows ${count(u.total, 'product')} that come close.`;
    return u.total ? `Finds ${count(u.total, 'product')}.` : 'Finds nothing.';
  }

  protected times(m: MissedSearch): string {
    return `${m.times === 1 ? 'Once' : `${m.times.toLocaleString('en-IN')} times`}, last on ${when(m.last)}`;
  }

  protected tryIt(event: Event): void {
    event.preventDefault();
    const field = (event.target as HTMLFormElement).elements.namedItem('q') as HTMLInputElement;
    this.ask(field.value);
  }

  protected tryAgain(words: string): void {
    this.ask(words);
    this.focus('#try-q', true);
  }

  protected teach(start: WordStart): void {
    this.changing.set(0);
    this.removing.set(0);
    this.adding.set({ ...start });
    this.focus('#teach [name="words"]', true);
  }

  protected stopAdding(): void {
    this.adding.set(null);
    this.focus('#teach-new');
  }

  protected added(page: WordsPage): void {
    this.words.set(page);
    this.messages.say('The search knows the new words now.');
    this.stopAdding();
    this.again();
  }

  protected startChanging(line: WordLine): void {
    this.problem.set(null);
    this.removing.set(0);
    this.adding.set(null);
    this.changing.set(line.id);
  }

  protected stopChanging(line: WordLine): void {
    this.changing.set(0);
    this.focus(`#change-${line.id}`);
  }

  protected changed(page: WordsPage, line: WordLine): void {
    this.words.set(page);
    this.messages.say('The change is saved.');
    this.again();
    this.changing.set(0);
    // a line that now is of another kind has moved
    this.focus(page.lines.some((l) => l.id === line.id) ? `#change-${line.id}` : '#words-h');
  }

  protected startRemoving(line: WordLine): void {
    this.problem.set(null);
    this.changing.set(0);
    this.removing.set(line.id);
    this.focus('#sure');
  }

  protected keep(line: WordLine): void {
    this.removing.set(0);
    this.focus(`#forget-${line.id}`);
  }

  protected async remove(line: WordLine): Promise<void> {
    const page = await this.change(`line ${line.id}`, () =>
      this.server.send<WordsPage>('DELETE', `/api/admin/words/${line.id}`),
    );
    this.removing.set(0);
    if (page) {
      this.words.set(page);
      this.messages.say('The search has forgotten those words.');
      this.again();
      this.focus('#words-h');
    }
  }

  protected async done(m: MissedSearch): Promise<void> {
    const worked = await this.change(`missed ${m.words}`, async () => {
      await this.server.send('POST', '/api/admin/searches/done', { words: m.words });
      return true;
    });
    if (worked) {
      this.missed.update((all) => (all ?? []).filter((x) => x.words !== m.words));
      this.messages.say(`“${m.words}” is off the list.`);
      this.focus('#missed-h');
    }
  }

  private ask(words: string): void {
    this.trying.set(words.trim().replace(/\s+/g, ' '));
    this.tries.update((n) => n + 1);
  }

  /** The words are new: the last try may now come out differently. */
  private again(): void {
    if (this.trying()) this.tries.update((n) => n + 1);
  }

  private async change<T>(at: string, work: () => Promise<T>): Promise<T | undefined> {
    if (this.busy()) return undefined;
    this.busy.set(true);
    this.problem.set(null);
    try {
      return await work();
    } catch (e) {
      this.problem.set({ at, text: why(e) });
      return undefined;
    } finally {
      this.busy.set(false);
    }
  }

  private async load(): Promise<void> {
    await Promise.all([
      this.server
        .get<MissedSearch[]>('/api/admin/searches')
        .then((m) => this.missed.set(m))
        .catch((e: unknown) => this.missedTrouble.set(why(e))),
      this.server
        .get<WordsPage>('/api/admin/words')
        .then((w) => this.words.set(w))
        .catch((e: unknown) => this.wordsTrouble.set(why(e))),
    ]);
  }

  private focus(selector: string, scroll = false): void {
    afterNextRender(
      {
        write: () => {
          const target = document.querySelector<HTMLElement>(selector);
          target?.focus({ preventScroll: !scroll });
          if (scroll) target?.scrollIntoView({ block: 'center', behavior: 'smooth' });
        },
      },
      { injector: this.injector },
    );
  }
}
