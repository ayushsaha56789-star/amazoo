import {
  afterNextRender,
  Component,
  computed,
  type ElementRef,
  inject,
  Injector,
  input,
  output,
  viewChild,
  type WritableSignal,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Link, Member, RoleInfo } from 'ui';
import { Messages } from 'ui';

import { Field, FormState } from '../core/forms';
import { Server } from '../core/server';
import { ROLE_NAMES } from '../core/staff';
import { when } from '../core/time';
import { LinkPanel } from './link-panel';
import { RolesField } from './roles-field';

/** What is open on the staff page. Only one thing at a time, so there is only one black button. */
export interface Open {
  /** Whose card, or "new" for somebody new. */
  id: number | 'new';
  what: 'change' | 'link' | 'shown';
  /** For "shown": who the new link is for, and the link. */
  name?: string;
  token?: string;
}

/** One person on the staff page: what they work on, how far they have come, and what an owner can do for them. */
@Component({
  selector: 'admin-person',
  imports: [Field, LinkPanel, RolesField, RouterLink],
  template: `
    <h3 class="h" tabindex="-1" #heading>
      {{ member().name }}
      @if (me()) {
        <span class="m">(you)</span>
      }
    </h3>
    <p class="email">{{ member().email }}</p>
    <p>{{ work() }}</p>
    <p class="m">{{ state() }}</p>
    @if (me()) {
      <div><a class="lk" routerLink="/account">Your account</a></div>
    } @else {
      @switch (mine()?.what) {
        @case ('change') {
          <form class="form" novalidate (submit)="save($event)">
            <admin-field label="Name" name="name" [value]="member().name" [first]="true" [error]="form.at('name')" />
            <admin-roles-field [roles]="roles()" [chosen]="member().roles" [error]="form.at('roles')" />
            @if (form.general(); as said) {
              <p class="err" role="alert">{{ said }}</p>
            }
            <div class="row">
              <button class="btn p" [disabled]="form.busy()">Save</button>
              <button class="btn" type="button" (click)="close()">Cancel</button>
            </div>
          </form>
        }
        @case ('link') {
          <form class="form" novalidate (submit)="makeLink($event)">
            @if (member().waiting) {
              <p>A new link for {{ member().name }} to choose a password and join.</p>
            } @else {
              <p>
                A link for {{ member().name }} to choose a new password. The old password keeps working until the link is
                used.
              </p>
              @if (member().phone) {
                <label class="tick">
                  <input type="checkbox" name="phone" value="yes" />
                  <span>Also set up the app on a new phone, for a phone that is lost or new</span>
                </label>
              }
            }
            @if (form.general(); as said) {
              <p class="err" role="alert">{{ said }}</p>
            }
            <div class="row">
              <button class="btn p" [disabled]="form.busy()">Make the link</button>
              <button class="btn" type="button" (click)="close()">Cancel</button>
            </div>
          </form>
        }
        @case ('shown') {
          <admin-link-panel [name]="member().name" [token]="mine()?.token ?? ''" (done)="close()" />
        }
        @default {
          <div class="row">
            @if (member().active) {
              <button class="btn s" type="button" (click)="show('change')">Change</button>
              <button class="btn s" type="button" (click)="show('link')">New link</button>
              <button class="btn s" type="button" (click)="switched.emit(false)">Switch off</button>
            } @else {
              <button class="btn s" type="button" (click)="switched.emit(true)">Switch on</button>
            }
          </div>
        }
      }
    }
  `,
  styles: `
    :host {
      display: grid;
      gap: 6px;
      justify-items: start;
      padding: 16px;
      border: 1px solid var(--line);
      border-radius: var(--radius-l);
      background: var(--s1);
    }
    .email {
      overflow-wrap: anywhere;
    }
    .row,
    .form,
    admin-link-panel {
      margin-top: 8px;
    }
  `,
})
export class PersonCard {
  readonly member = input.required<Member>();
  readonly roles = input.required<readonly RoleInfo[]>();
  /** The person signed in, who cannot change their own work or switch themselves off. */
  readonly me = input(false);
  readonly open = input.required<WritableSignal<Open | null>>();
  /** Something about this person changed on the server. */
  readonly changed = output<void>();
  /** Switch the account on (true) or off (false). The page does it, with a button to undo. */
  readonly switched = output<boolean>();

  private readonly server = inject(Server);
  private readonly messages = inject(Messages);
  private readonly injector = inject(Injector);
  private readonly heading = viewChild.required<ElementRef<HTMLElement>>('heading');
  protected readonly form = new FormState();

  protected readonly mine = computed(() => {
    const open = this.open()();
    return open?.id === this.member().id ? open : null;
  });
  protected readonly work = computed(
    () => `Works on: ${this.member().roles.map((r) => ROLE_NAMES[r]).join(', ') || 'nothing yet'}`,
  );
  protected readonly state = computed(() => {
    const m = this.member();
    const said: string[] = [];
    if (!m.active) said.push('Switched off: cannot sign in.');
    if (m.waiting) said.push(m.link ? 'Has not joined yet. The link still works.' : 'Has not joined yet, and the link no longer works.');
    else if (m.link) said.push('A link for a new password is open.');
    if (!m.waiting && !m.phone) said.push('Has not set up the app for the codes yet.');
    if (m.lastIn) said.push(`Last signed in ${when(m.lastIn)}.`);
    else if (!m.waiting) said.push('Has not signed in yet.');
    return said.join(' ');
  });

  protected show(what: Open['what']): void {
    this.form.clear();
    this.open().set({ id: this.member().id, what });
    if (what !== 'change') this.focusHeading();
  }

  protected close(): void {
    this.form.clear();
    this.open().set(null);
    this.focusHeading();
  }

  protected save(event: Event): void {
    void this.form.send(event, async (v) => {
      await this.server.send('PUT', `/api/admin/staff/${this.member().id}`, { name: v.text('name'), roles: v.all('roles') });
      this.messages.say('Saved.');
      this.close();
      this.changed.emit();
    });
  }

  protected makeLink(event: Event): void {
    void this.form.send(event, async (v) => {
      const link = await this.server.send<Link>('POST', `/api/admin/staff/${this.member().id}/link`, {
        phone: v.all('phone').length > 0,
      });
      this.open().set({ id: this.member().id, what: 'shown', token: link.token });
      this.focusHeading();
      this.changed.emit();
    });
  }

  /** The button that had the focus is gone: the name of the person takes it, so the Tab key goes on from here. */
  private focusHeading(): void {
    afterNextRender({ write: () => this.heading().nativeElement.focus() }, { injector: this.injector });
  }
}
