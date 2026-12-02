import { afterNextRender, Component, computed, type ElementRef, inject, Injector, signal, viewChild } from '@angular/core';
import type { Link, Member, View } from 'ui';
import { Messages } from 'ui';

import { Field, FormState } from '../core/forms';
import { Server, why } from '../core/server';
import { Staff } from '../core/staff';
import { LinkPanel } from './link-panel';
import { type Open, PersonCard } from './person';
import { RolesField } from './roles-field';

/** Owners only: who works on the shop and on what. Somebody new joins through a link that the owner sends on. */
@Component({
  selector: 'admin-staff-page',
  imports: [Field, LinkPanel, PersonCard, RolesField],
  template: `
    <div class="in page">
      <h1 class="d">Staff</h1>
      @if (view(); as v) {
        <section class="stack" aria-labelledby="new-title">
          <h2 class="h" id="new-title" tabindex="-1" #newTitle>Somebody new</h2>
          @if (adding(); as a) {
            @if (a.what === 'shown') {
              <admin-link-panel class="panel" [name]="a.name ?? ''" [token]="a.token ?? ''" (done)="closeNew()" />
            } @else {
              <form class="form" novalidate (submit)="invite($event)">
                <admin-field label="Name" name="name" [first]="true" [error]="form.at('name')" />
                <admin-field label="E-mail address" name="email" type="email" [plain]="true" [error]="form.at('email')" />
                <admin-roles-field [roles]="v.roles" [error]="form.at('roles')" />
                @if (form.general(); as said) {
                  <p class="err" role="alert">{{ said }}</p>
                }
                <div class="row">
                  <button class="btn p" [disabled]="form.busy()">Make the link</button>
                  <button class="btn" type="button" (click)="closeNew()">Cancel</button>
                </div>
              </form>
            }
          } @else {
            <p class="m">They get a link to choose a password and to set up the app for the codes on their phone.</p>
            <div><button class="btn" type="button" [class.p]="!open()" (click)="openNew()">Add somebody</button></div>
          }
        </section>

        <section class="stack" aria-labelledby="people-title">
          <h2 class="h" id="people-title" tabindex="-1" #peopleTitle>People</h2>
          <ul class="people">
            @for (m of active(); track m.id) {
              <li>
                <admin-person
                  [member]="m"
                  [roles]="v.roles"
                  [me]="staff.isMe(m.email)"
                  [open]="open"
                  (changed)="load()"
                  (switched)="flip(m, $event)"
                />
              </li>
            }
          </ul>
          @if (off().length) {
            <details>
              <summary>Switched off: {{ off().length }}</summary>
              <ul class="people">
                @for (m of off(); track m.id) {
                  <li>
                    <admin-person
                      [member]="m"
                      [roles]="v.roles"
                      [me]="staff.isMe(m.email)"
                      [open]="open"
                      (changed)="load()"
                      (switched)="flip(m, $event)"
                    />
                  </li>
                }
              </ul>
            </details>
          }
        </section>
      } @else if (trouble()) {
        <p class="err" role="alert">{{ trouble() }}</p>
        <div><button class="btn p" type="button" (click)="load()">Try again</button></div>
      } @else {
        <p class="m" role="status">Asking the server.</p>
      }
    </div>
  `,
  styles: `
    .people {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 340px), 1fr));
      gap: 12px;
      width: 100%;
    }
    details {
      width: 100%;
    }
    summary {
      padding-block: 10px;
      line-height: 24px;
      font-weight: 600;
      cursor: pointer;
    }
    details[open] summary {
      margin-bottom: 8px;
    }
    admin-link-panel {
      width: min(100%, 560px);
      padding: 16px;
    }
  `,
})
export class StaffPage {
  protected readonly staff = inject(Staff);
  private readonly server = inject(Server);
  private readonly messages = inject(Messages);
  private readonly injector = inject(Injector);
  private readonly newTitle = viewChild<ElementRef<HTMLElement>>('newTitle');
  private readonly peopleTitle = viewChild<ElementRef<HTMLElement>>('peopleTitle');

  protected readonly form = new FormState();
  protected readonly view = signal<View | null>(null);
  protected readonly trouble = signal('');
  protected readonly open = signal<Open | null>(null);

  protected readonly adding = computed(() => {
    const open = this.open();
    return open?.id === 'new' ? open : null;
  });
  protected readonly active = computed(() => this.view()?.people.filter((m) => m.active) ?? []);
  protected readonly off = computed(() => this.view()?.people.filter((m) => !m.active) ?? []);

  constructor() {
    void this.load();
  }

  protected async load(): Promise<void> {
    try {
      this.view.set(await this.server.get<View>('/api/admin/staff'));
      this.trouble.set('');
    } catch (e) {
      this.trouble.set(why(e));
    }
  }

  protected openNew(): void {
    this.form.clear();
    this.open.set({ id: 'new', what: 'change' });
  }

  protected closeNew(): void {
    this.form.clear();
    this.open.set(null);
    this.focus(this.newTitle);
  }

  protected invite(event: Event): void {
    void this.form.send(event, async (v) => {
      const name = v.text('name');
      const link = await this.server.send<Link>('POST', '/api/admin/staff', {
        name,
        email: v.text('email'),
        roles: v.all('roles'),
      });
      this.open.set({ id: 'new', what: 'shown', name, token: link.token });
      this.focus(this.newTitle);
      await this.load();
    });
  }

  /** Switching off takes effect at once: whoever it is, is signed out. The message at the bottom can undo it. */
  protected async flip(m: Member, active: boolean): Promise<void> {
    try {
      await this.server.send('POST', `/api/admin/staff/${m.id}/${active ? 'on' : 'off'}`);
    } catch (e) {
      this.messages.say(why(e));
      return;
    }
    await this.load();
    // the card moved to the other list, and the button with the focus went with it
    this.focus(this.peopleTitle, true);
    if (active) this.messages.say(`${m.name} can sign in again.`);
    else this.messages.say(`${m.name} is switched off.`, { label: 'Undo', run: () => void this.flip(m, true) });
  }

  private focus(target: () => ElementRef<HTMLElement> | undefined, onlyIfLost = false): void {
    afterNextRender(
      {
        write: () => {
          const now = document.activeElement;
          if (onlyIfLost && now && now !== document.body && now.isConnected) return;
          target()?.nativeElement.focus();
        },
      },
      { injector: this.injector },
    );
  }
}
