import { afterNextRender, Component, inject, Injector, signal } from '@angular/core';
import type { SellerApproved, SellerFile, SellerList, SellerReason } from 'ui';
import { Messages } from 'ui';

import { Area } from '../catalogue/fields';
import { FormState } from '../core/forms';
import { Server, why } from '../core/server';
import { when } from '../core/time';
import { LinkPanel } from '../staff/link-panel';
import { FILTERS, loginSaid, type Status, STATUS_NAMES } from './words';

const API = '/api/admin/sellers';

/**
 * Owners only: the businesses that applied on the shop's page "Sell on …". An owner reads each application, checks it,
 * and approves or refuses it with a reason the applicant reads. An approved seller gets a link by e-mail to set up an
 * account on this website, which shows them only their own page. A seller can be stopped, with a reason: the account
 * is switched off at once. Every step is in the log.
 */
@Component({
  selector: 'admin-sellers-page',
  imports: [Area, LinkPanel],
  template: `
    <div class="in page">
      <h1 class="d" id="sellers-title" tabindex="-1">Sellers</h1>
      <p class="m intro">
        Businesses apply on the shop's page "Sell on …". The shop checked the form of the PAN, the GSTIN and the IFSC.
        Before you approve, look the GSTIN up on the GST portal ("Search Taxpayer") and check that the name and the state
        are the same. An approved seller gets a link by e-mail to set up an account here, which shows them only their
        own page.
      </p>

      @if (link(); as l) {
        <section class="panel" aria-labelledby="link-title">
          <h2 class="h" id="link-title" tabindex="-1">The link for {{ l.name }}</h2>
          <admin-link-panel [name]="l.name" [token]="l.token" [emailed]="l.emailed" (done)="linkDone()" />
        </section>
      }

      @if (file(); as f) {
        <section class="panel file" aria-labelledby="file-title">
          <div class="row">
            <button class="btn s" type="button" (click)="close()">Back to the list</button>
          </div>
          <h2 class="h" id="file-title" tabindex="-1">
            {{ f.shownName }} <span class="state" [class.on]="f.status === 'WAITING'">{{ STATUS_NAMES[f.status] }}</span>
          </h2>
          @if (f.reason) {
            <p class="why"><strong>{{ f.status === 'STOPPED' ? 'Why it was stopped' : 'Why it was refused' }}:</strong> {{ f.reason }}</p>
          }
          <dl class="facts">
            <dt>Name of the business</dt>
            <dd>{{ f.businessName }}</dd>
            <dt>Who we talk to</dt>
            <dd>{{ f.contactName }}</dd>
            <dt>Mobile number</dt>
            <dd>{{ f.mobile }}</dd>
            <dt>E-mail address</dt>
            <dd>{{ f.email }}</dd>
            <dt>PAN</dt>
            <dd class="code">{{ f.pan }}</dd>
            <dt>GSTIN</dt>
            <dd class="code">{{ f.gstin }}</dd>
            <dt>Pickup address</dt>
            <dd>{{ f.address }}, {{ f.town }}, {{ f.state }} {{ f.pin }}</dd>
            <dt>Bank account</dt>
            <dd>{{ f.holder }}, the number ending in {{ f.bankLast4 }}, IFSC <span class="code">{{ f.ifsc }}</span></dd>
            <dt>Applied</dt>
            <dd>{{ when(f.appliedAt) }}</dd>
            @if (f.decidedAt) {
              <dt>{{ f.status === 'REFUSED' ? 'Refused' : 'Approved' }}</dt>
              <dd>{{ when(f.decidedAt) }}</dd>
            }
            @if (f.stoppedAt) {
              <dt>Stopped</dt>
              <dd>{{ when(f.stoppedAt) }}</dd>
            }
          </dl>
          @if (loginSaid(f, when); as said) {
            <p>{{ said }}</p>
          }
          @if (f.status === 'APPROVED' && !f.selling) {
            <p class="why">
              Not selling yet. Their products go on sale once the commission for sellers is set on the Shop page, and
              they have written how shoppers reach them on their own page.
            </p>
          }
          @if (f.others.length) {
            <h3 class="l">Other applications of this mobile number, PAN or GSTIN</h3>
            <ul class="others">
              @for (o of f.others; track o.id) {
                <li>
                  <button class="lk" type="button" (click)="open(o.id)">{{ o.shownName }}</button>
                  ({{ o.businessName }}): {{ STATUS_NAMES[o.status] }}, applied {{ when(o.appliedAt) }}
                </li>
              }
            </ul>
          }

          @if (f.status === 'WAITING') {
            <h3 class="l">Approve</h3>
            @if (approving()) {
              <p>
                Approve {{ f.shownName }}? We make their account on this website, with only their own page, and e-mail
                them a link to set it up.
              </p>
              <div class="row">
                <button class="btn p s" type="button" id="sure" [disabled]="busy()" (click)="approve(f)">
                  Yes, approve
                </button>
                <button class="btn s" type="button" (click)="notYet()">Not yet</button>
              </div>
            } @else {
              <div class="row">
                <button class="btn p s" type="button" id="approve" (click)="startApproving()">Approve</button>
              </div>
            }
            <form class="form" novalidate aria-labelledby="refuse-title" (submit)="refuse($event, f)">
              <h3 class="l" id="refuse-title">Refuse</h3>
              <admin-area
                label="Why? The applicant reads it"
                name="reason"
                [rows]="3"
                [maxlength]="500"
                [error]="refusing.at('reason')"
              />
              @if (refusing.general(); as said) {
                <p class="err" role="alert">{{ said }}</p>
              }
              <div><button class="btn s" [disabled]="refusing.busy()">Refuse the application</button></div>
            </form>
          } @else if (f.status === 'APPROVED') {
            <div class="row">
              <button class="btn s" type="button" [disabled]="busy()" (click)="newLink(f)">Make a new link</button>
            </div>
            <form class="form" novalidate aria-labelledby="stop-title" (submit)="stop($event, f)">
              <h3 class="l" id="stop-title">Stop the seller</h3>
              <admin-area
                label="Why? The seller reads it"
                name="reason"
                [rows]="3"
                [maxlength]="500"
                hint="Their account here is switched off at once."
                [error]="stopping.at('reason')"
              />
              @if (stopping.general(); as said) {
                <p class="err" role="alert">{{ said }}</p>
              }
              <div><button class="btn s" [disabled]="stopping.busy()">Stop the seller</button></div>
            </form>
          }
          @if (problem(); as said) {
            <p class="err" role="alert">{{ said }}</p>
          }
        </section>
      } @else {
        <div class="filters" role="group" aria-label="Show the applications">
          @for (f of FILTERS; track f.label) {
            <button class="btn s" type="button" [attr.aria-pressed]="status() === f.status" (click)="show(f.status)">
              {{ f.label }}{{ f.status === 'WAITING' && list() ? ' (' + list()!.waiting + ')' : '' }}
            </button>
          }
        </div>
        @if (trouble(); as said) {
          <p class="err" role="alert">{{ said }}</p>
        } @else if (list(); as l) {
          <ol class="rows" aria-labelledby="sellers-title">
            @for (r of l.rows; track r.id) {
              <li class="panel">
                <div class="what">
                  <p>
                    <strong>{{ r.shownName }}</strong>
                    <span class="state" [class.on]="r.status === 'WAITING'">{{ STATUS_NAMES[r.status] }}</span>
                  </p>
                  <p>{{ r.businessName }} · {{ r.contactName }} · {{ r.state }}</p>
                  <p class="m small">Applied {{ when(r.appliedAt) }}</p>
                </div>
                <button
                  class="btn s"
                  type="button"
                  [id]="'open-' + r.id"
                  [attr.aria-label]="'Open the application of ' + r.shownName"
                  (click)="open(r.id)"
                >
                  Open
                </button>
              </li>
            } @empty {
              <li class="m">{{ status() === 'WAITING' ? 'No application waits for an answer.' : 'There are none.' }}</li>
            }
          </ol>
        } @else {
          <p class="m" role="status">Asking the server.</p>
        }
      }
    </div>
  `,
  styles: `
    .intro {
      max-width: 640px;
    }
    .filters,
    .row {
      display: flex;
      flex-wrap: wrap;
      gap: 8px;
    }
    .filters [aria-pressed='true'] {
      background: var(--tint);
      border-color: transparent;
    }
    .rows {
      display: grid;
      gap: 8px;
      max-width: 820px;
      padding: 0;
      list-style: none;
    }
    .rows > li {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 8px 16px;
    }
    .what {
      display: grid;
      gap: 2px;
      min-width: 0;
    }
    .what p,
    .file p {
      margin: 0;
      overflow-wrap: anywhere;
    }
    .file {
      display: grid;
      gap: 12px;
      max-width: 820px;
    }
    .file h2,
    .file h3 {
      margin: 0;
    }
    .facts {
      display: grid;
      grid-template-columns: minmax(120px, max-content) 1fr;
      gap: 4px 16px;
      margin: 0;
    }
    .facts dt {
      color: var(--mut);
    }
    .facts dd {
      margin: 0;
      overflow-wrap: anywhere;
    }
    .why {
      white-space: pre-line;
    }
    .others {
      margin: 0;
      padding-left: 20px;
    }
    .form {
      max-width: 560px;
    }
    .code {
      letter-spacing: 0.04em;
    }
    .state {
      display: inline-block;
      margin-left: 8px;
      padding: 0 8px;
      border: 1px solid var(--line);
      border-radius: var(--round);
      font-size: 13px;
      line-height: 22px;
      font-weight: 500;
      color: var(--mut);
      vertical-align: middle;
    }
    .state.on {
      border-color: transparent;
      background: var(--tint);
      color: inherit;
    }
    .small {
      font-size: 14px;
      line-height: 20px;
    }
  `,
})
export class SellersPage {
  private readonly server = inject(Server);
  private readonly messages = inject(Messages);
  private readonly injector = inject(Injector);

  protected readonly status = signal<Status | null>('WAITING');
  protected readonly list = signal<SellerList | null>(null);
  protected readonly trouble = signal('');
  /** The application that is open, or nothing: then the list shows. */
  protected readonly file = signal<SellerFile | null>(null);
  /** The link of a seller's account, shown this once. */
  protected readonly link = signal<{ name: string; token: string; emailed: boolean } | null>(null);
  protected readonly approving = signal(false);
  protected readonly busy = signal(false);
  protected readonly problem = signal('');
  protected readonly refusing = new FormState();
  protected readonly stopping = new FormState();

  protected readonly FILTERS = FILTERS;
  protected readonly STATUS_NAMES = STATUS_NAMES;
  protected readonly when = when;
  protected readonly loginSaid = loginSaid;

  /** The row to give the focus back to, when the list shows again. */
  private last: number | null = null;

  constructor() {
    void this.load();
  }

  protected show(status: Status | null): void {
    this.status.set(status);
    void this.load();
  }

  protected async open(id: number): Promise<void> {
    this.problem.set('');
    this.approving.set(false);
    this.refusing.clear();
    this.stopping.clear();
    try {
      this.file.set(await this.server.get<SellerFile>(`${API}/${id}`));
      this.last ??= id;
      this.focus('file-title');
    } catch (e) {
      this.trouble.set(why(e));
    }
  }

  protected close(): void {
    this.file.set(null);
    const last = this.last;
    this.last = null;
    void this.load().then(() => this.focus(last == null ? 'sellers-title' : `open-${last}`));
  }

  protected startApproving(): void {
    this.problem.set('');
    this.approving.set(true);
    this.focus('sure');
  }

  protected notYet(): void {
    this.approving.set(false);
    this.focus('approve');
  }

  protected async approve(f: SellerFile): Promise<void> {
    await this.linked(f, 'approve', `Approved ${f.shownName}.`);
  }

  protected async newLink(f: SellerFile): Promise<void> {
    await this.linked(f, 'link', `Made a new link for ${f.shownName}. The one before no longer works.`);
  }

  protected async refuse(event: Event, f: SellerFile): Promise<void> {
    const done = await this.refusing.send(event, async (v) => {
      const reason: SellerReason = { reason: v.text('reason') };
      this.file.set(await this.server.send<SellerFile>('POST', `${API}/${f.id}/refuse`, reason));
    });
    if (done) {
      this.messages.say(`Refused the application of ${f.shownName}. We e-mailed them why.`);
      this.focus('file-title');
    }
  }

  protected async stop(event: Event, f: SellerFile): Promise<void> {
    const done = await this.stopping.send(event, async (v) => {
      const reason: SellerReason = { reason: v.text('reason') };
      this.file.set(await this.server.send<SellerFile>('POST', `${API}/${f.id}/stop`, reason));
    });
    if (done) {
      this.messages.say(`Stopped ${f.shownName}. Their account is switched off, and we e-mailed them why.`);
      this.focus('file-title');
    }
  }

  protected linkDone(): void {
    this.link.set(null);
    this.focus('file-title');
  }

  private async linked(f: SellerFile, step: 'approve' | 'link', said: string): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.problem.set('');
    try {
      const made = await this.server.send<SellerApproved>('POST', `${API}/${f.id}/${step}`);
      this.file.set(made.seller);
      this.link.set({ name: made.seller.contactName, token: made.token, emailed: made.emailed });
      this.messages.say(said);
      this.focus('link-title');
    } catch (e) {
      this.problem.set(why(e));
    } finally {
      this.approving.set(false);
      this.busy.set(false);
    }
  }

  private async load(): Promise<void> {
    const status = this.status();
    try {
      const list = await this.server.get<SellerList>(status ? `${API}?status=${status}` : API);
      if (status === this.status()) this.list.set(list);
      this.trouble.set('');
    } catch (e) {
      this.trouble.set(why(e));
    }
  }

  private focus(id: string): void {
    afterNextRender({ write: () => document.getElementById(id)?.focus() }, { injector: this.injector });
  }
}
