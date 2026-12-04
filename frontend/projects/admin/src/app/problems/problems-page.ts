import { afterNextRender, Component, inject, Injector, signal } from '@angular/core';
import type { Problem, ProblemList } from 'ui';
import { Messages } from 'ui';

import { copy } from '../core/forms';
import { about, Server, why } from '../core/server';
import { when } from '../core/time';
import { details, happened, KIND_NAMES, standing, testSent } from './words';

const API = '/api/admin/problems';

/**
 * What went wrong on the server, for the owners: failures, answers that took too long, and what the server checks by
 * itself. The owners get an email of each; here they see them all, mark each as dealt with, and send a test email to
 * see that the emails arrive. Nothing here is about a shopper: the server blanks out numbers, addresses and anything
 * in quotes before it keeps a problem. Only the owners come here.
 */
@Component({
  selector: 'admin-problems-page',
  template: `
    <div class="in page">
      <h1 class="d">Problems</h1>
      <p class="m intro">
        What went wrong on the server: a failure, an answer that took too long, or something the
        server checks by itself, such as how full its disk is. Nothing here is about a shopper:
        numbers, addresses and anything in quotes are blanked out. Problems are kept for 90 days.
      </p>
      @if (trouble(); as said) {
        <p class="err" role="alert">{{ said }}</p>
      } @else if (page(); as p) {
        <section class="part" aria-labelledby="open">
          <h2 class="h" id="open" tabindex="-1">Open</h2>
          @if (doneTrouble(); as said) {
            <p class="err" role="alert">{{ said }}</p>
          }
          @if (p.open.length) {
            <ul class="problems" aria-labelledby="open">
              @for (x of p.open; track x.id) {
                <li class="panel problem">
                  <h3 class="sub">{{ x.what }}</h3>
                  <p class="meta">
                    <span class="kind" [class.err]="x.kind === 'FAILURE' || x.kind === 'PAGE'">{{
                      kinds[x.kind]
                    }}</span>
                    <span class="code place">{{ x.place }}</span>
                  </p>
                  <p class="m when">{{ happened(x) }} · {{ standing(x) }}</p>
                  <details>
                    <summary>Details for whoever looks after the server</summary>
                    <div class="inside">
                      <pre class="code sample">{{ x.sample }}</pre>
                      <div>
                        <button
                          type="button"
                          class="btn s"
                          [attr.aria-label]="'Copy the details of ' + x.what"
                          (click)="copyDetails(x)"
                        >
                          Copy the details
                        </button>
                      </div>
                    </div>
                  </details>
                  <div>
                    <button
                      type="button"
                      class="btn s"
                      [disabled]="busy()"
                      [attr.aria-label]="'Mark as dealt with: ' + x.what"
                      (click)="done(x)"
                    >
                      Mark as dealt with
                    </button>
                  </div>
                </li>
              }
            </ul>
          } @else {
            <p class="m">Nothing is wrong right now.</p>
          }
        </section>

        @if (p.done.length) {
          <section class="part" aria-labelledby="done">
            <h2 class="h" id="done">Dealt with in the last 30 days</h2>
            <ul class="lines" aria-labelledby="done">
              @for (x of p.done; track x.id) {
                <li>
                  <span class="what">{{ x.what }}</span>
                  <span class="m">{{ kinds[x.kind] }} · <span class="code">{{ x.place }}</span></span>
                  <span class="m">{{ happened(x) }} · {{ standing(x) }}</span>
                </li>
              }
            </ul>
          </section>
        }

        <section class="panel part" aria-labelledby="who">
          <h2 class="h" id="who">Who hears of problems</h2>
          @if (p.owners.length) {
            <div class="said">
              <p>Emails about problems go to the owners:</p>
              <ul class="owners">
                @for (o of p.owners; track o) {
                  <li class="code">{{ o }}</li>
                }
              </ul>
            </div>
          } @else {
            <p class="err">No owner has an account that is in use, so nobody hears of problems.</p>
          }
          @if (p.testInbox) {
            <p class="m">
              This shop runs for tests, so no email leaves: yours show in the test mailbox at the
              bottom of this page.
            </p>
          } @else if (!p.email) {
            <p class="err">
              No email service is set up on the server, so the emails about problems wait until one
              is. Whoever runs the server sets it up.
            </p>
          }
          <ul class="rules m">
            <li>An email tells of what is new, at most one email in 15 minutes.</li>
            <li>An answer that took too long is told of once it happened 5 times.</li>
            <li>A failure in a page of the shop is told of once it happened 3 times.</li>
            <li>
              A problem that goes on is told of again after 6 hours at the soonest, until it is marked
              as dealt with.
            </li>
            <li>A problem marked as dealt with that happens again is open again.</li>
          </ul>
          @if (testTrouble(); as said) {
            <p class="err" role="alert">{{ said }}</p>
          }
          <div>
            <button type="button" class="btn" [disabled]="busy()" (click)="test(p)">
              Send a test email
            </button>
          </div>
        </section>

        @if (p.testInbox) {
          <section class="panel part" aria-labelledby="mailbox">
            <h2 class="h" id="mailbox">Test mailbox</h2>
            <p class="m">Your emails about problems from the last day, as they would arrive.</p>
            @if (p.mails.length) {
              <ul class="lines" aria-labelledby="mailbox">
                @for (m of p.mails; track $index) {
                  <li>
                    <span class="what">{{ m.subject }}</span>
                    <span class="m">{{ when(m.at) }}</span>
                    <span class="body">{{ m.body }}</span>
                  </li>
                }
              </ul>
            } @else {
              <p class="m">No email yet.</p>
            }
          </section>
        }
      } @else {
        <p class="m" role="status">Asking the server.</p>
      }
    </div>
  `,
  styles: `
    .intro {
      width: min(100%, 680px);
    }
    .part {
      display: grid;
      gap: 12px;
      align-content: start;
      width: min(100%, 860px);
    }
    .part h2,
    .part p {
      margin: 0;
    }
    .problems,
    .lines,
    .owners {
      display: grid;
      gap: 12px;
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .problem {
      display: grid;
      gap: 6px;
      overflow-wrap: anywhere;
    }
    .sub {
      margin: 0;
      font-size: 16px;
      line-height: 24px;
      font-weight: 600;
    }
    .meta {
      display: flex;
      flex-wrap: wrap;
      gap: 4px 12px;
      font-size: 14px;
      line-height: 20px;
    }
    .kind {
      font-weight: 600;
    }
    .when {
      font-size: 14px;
      line-height: 20px;
    }
    summary {
      padding-block: 10px;
      line-height: 24px;
      font-weight: 600;
      cursor: pointer;
    }
    .inside {
      display: grid;
      gap: 8px;
    }
    .sample {
      margin: 0;
      padding: 10px 12px;
      border-radius: var(--radius);
      background: var(--s1);
      font-size: 13px;
      line-height: 20px;
      white-space: pre-wrap;
      overflow-wrap: anywhere;
    }
    .lines {
      gap: 8px;
    }
    .lines li {
      display: grid;
      gap: 2px;
      padding: 8px 12px;
      border-radius: var(--radius);
      border: 1px solid var(--line);
      overflow-wrap: anywhere;
    }
    .what {
      font-weight: 600;
    }
    .body {
      white-space: pre-wrap;
    }
    .said {
      display: grid;
      gap: 4px;
    }
    .owners {
      gap: 2px;
      overflow-wrap: anywhere;
    }
    .rules {
      display: grid;
      gap: 4px;
      margin: 0;
      padding-left: 22px;
    }
  `,
})
export class ProblemsPage {
  private readonly server = inject(Server);
  private readonly messages = inject(Messages);
  private readonly injector = inject(Injector);

  protected readonly page = signal<ProblemList | null>(null);
  protected readonly trouble = signal('');
  protected readonly doneTrouble = signal('');
  protected readonly testTrouble = signal('');
  protected readonly busy = signal(false);
  protected readonly kinds = KIND_NAMES;
  protected readonly happened = happened;
  protected readonly standing = standing;
  protected readonly when = when;

  constructor() {
    void this.load();
  }

  protected copyDetails(p: Problem): void {
    void copy(this.messages, details(p), 'The details are');
  }

  protected async done(p: Problem): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.doneTrouble.set('');
    try {
      await this.server.send<Problem>('POST', `${API}/${p.id}/done`);
      this.messages.say(`“${p.what}” is marked as dealt with.`);
      await this.load();
      // the button is gone with the problem: the list it was in takes the focus
      this.focus('open');
    } catch (e) {
      this.doneTrouble.set(why(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected async test(list: ProblemList): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.testTrouble.set('');
    try {
      await this.server.send<Problem>('POST', `${API}/test`);
      this.messages.say(testSent(list));
      await this.load();
    } catch (e) {
      this.testTrouble.set(about(e, 'test') || why(e));
    } finally {
      this.busy.set(false);
    }
  }

  private async load(): Promise<void> {
    try {
      this.page.set(await this.server.get<ProblemList>(API));
    } catch (e) {
      this.trouble.set(why(e));
    }
  }

  private focus(id: string): void {
    afterNextRender({ write: () => document.getElementById(id)?.focus() }, { injector: this.injector });
  }
}
