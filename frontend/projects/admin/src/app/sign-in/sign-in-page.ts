import { Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router } from '@angular/router';
import type { Me, Phone } from 'ui';

import { Field, FormState } from '../core/forms';
import { backTo } from '../core/guards';
import { Server, why } from '../core/server';
import { Staff } from '../core/staff';
import { PhoneSetup } from './phone-setup';
import { SpareCodes } from './spare-codes';

const NEW_PASSWORD = 'At least 12 letters. Three or four words are strong and easy to remember.';

/**
 * Signing in, one step at a time: the password, then the code from the phone. The very first account and a new phone
 * are set up here as well. Which step shows is what the server says about this browser.
 */
@Component({
  selector: 'admin-sign-in-page',
  imports: [Field, PhoneSetup, SpareCodes],
  template: `
    <div class="door">
      <div class="card">
      <span class="mark" aria-hidden="true"><svg viewBox="0 0 24 24"><path d="M6 8h12M6 12h12M6 16h7" /></svg></span>
      @switch (step()) {
        @case ('password') {
          <h1 class="d">Sign in</h1>
          <p class="m">Welcome back. Sign in to look after the shop.</p>
          <form class="form" novalidate (submit)="signIn($event)">
            <admin-field
              label="E-mail address"
              name="email"
              type="email"
              autocomplete="username"
              [plain]="true"
              [first]="true"
              [error]="form.at('email')"
            />
            <admin-field
              label="Password"
              name="password"
              type="password"
              autocomplete="current-password"
              [plain]="true"
              [error]="form.at('password')"
            />
            @if (form.general(); as said) {
              <p class="err" role="alert">{{ said }}</p>
            }
            <div><button class="btn p" [disabled]="form.busy()">Next</button></div>
          </form>
          <p class="hint">Forgot the password or lost the phone? An owner of the shop can make you a new link.</p>
        }
        @case ('first') {
          <h1 class="d">Make the first account</h1>
          <p>
            Nobody can sign in yet. The server has written a code into its log, on the line that begins with "Nobody can
            sign in". The account you make now belongs to an owner, who may do everything.
          </p>
          <form class="form" novalidate (submit)="first($event)">
            <admin-field label="Code from the log of the server" name="code" [plain]="true" [first]="true" [error]="form.at('code')" />
            <admin-field label="Your name" name="name" autocomplete="name" [error]="form.at('name')" />
            <admin-field
              label="Your e-mail address"
              name="email"
              type="email"
              autocomplete="username"
              [plain]="true"
              [error]="form.at('email')"
            />
            <admin-field
              label="Choose a password"
              name="password"
              type="password"
              autocomplete="new-password"
              [plain]="true"
              [hint]="newPassword"
              [error]="form.at('password')"
            />
            @if (form.general(); as said) {
              <p class="err" role="alert">{{ said }}</p>
            }
            <div><button class="btn p" [disabled]="form.busy()">Make the account</button></div>
          </form>
        }
        @case ('code') {
          <h1 class="d">The code from your phone</h1>
          <p>Hello {{ staff.me()?.name }}. Open the app for the codes on your phone and type the 6 digits it shows now.</p>
          <form class="form" novalidate (submit)="code($event)">
            @if (spare()) {
              <admin-field
                label="A spare code"
                name="code"
                autocomplete="off"
                hint="It looks like k7mf-2xqp-9d4w. Each one works once."
                [plain]="true"
                [first]="true"
                [error]="form.at('code')"
              />
            } @else {
              <admin-field
                label="The 6 digits from the app"
                name="code"
                autocomplete="one-time-code"
                inputmode="numeric"
                [maxlength]="6"
                [plain]="true"
                [first]="true"
                [error]="form.at('code')"
              />
            }
            @if (form.general(); as said) {
              <p class="err" role="alert">{{ said }}</p>
            }
            <div><button class="btn p" [disabled]="form.busy()">Sign in</button></div>
          </form>
          <div class="row">
            <button class="lk" type="button" (click)="useSpare(!spare())">
              {{ spare() ? 'Use the app instead' : 'Use a spare code instead' }}
            </button>
            <button class="lk" type="button" (click)="startAgain()">Start again</button>
          </div>
        }
        @case ('phone') {
          <h1 class="d">Set up the app for the codes</h1>
          <p>
            From now on, signing in takes your password and a code from your phone. Somebody who finds out the password
            still cannot sign in.
          </p>
          @if (phone(); as p) {
            <admin-phone-setup [phone]="p" (done)="codes.set($event)" />
          } @else if (trouble()) {
            <p class="err" role="alert">{{ trouble() }}</p>
            <div><button class="btn p" type="button" (click)="askForPhone()">Try again</button></div>
          } @else {
            <p class="m" role="status">Making a square code for your phone.</p>
          }
        }
        @case ('codes') {
          <h1 class="d">Keep your spare codes</h1>
          <admin-spare-codes [codes]="codes() ?? []" (done)="finish()" />
        }
        @case ('in') {
          <h1 class="d">Signed in</h1>
          <p class="m" role="status">Opening the admin website.</p>
        }
        @default {
          <h1 class="d">Sign in</h1>
          @if (trouble()) {
            <p class="err" role="alert">{{ trouble() }}</p>
            <div><button class="btn p" type="button" (click)="load()">Try again</button></div>
          } @else {
            <p class="m" role="status">Asking the server.</p>
          }
        }
      }
      @if ((step() === 'password' || step() === 'first') && staff.me()?.sample) {
        <div class="or stack">
          <p>On this computer you can look around without a password and a phone.</p>
          <button class="btn" type="button" [disabled]="form.busy()" (click)="sample()">Sign in as the sample owner</button>
        </div>
      }
      </div>
    </div>
  `,
})
export class SignInPage {
  /** Where to go afterwards, from the address: /sign-in?back=/log */
  readonly back = input<string>();

  protected readonly staff = inject(Staff);
  private readonly server = inject(Server);
  private readonly router = inject(Router);

  protected readonly form = new FormState();
  protected readonly newPassword = NEW_PASSWORD;
  protected readonly spare = signal(false);
  protected readonly phone = signal<Phone | null>(null);
  /** The spare codes of a phone that was just set up: shown before going on. */
  protected readonly codes = signal<string[] | null>(null);
  protected readonly trouble = signal('');
  private asking = false;

  protected readonly step = computed(() => {
    if (this.codes()) return 'codes';
    const me = this.staff.me();
    if (!me) return 'wait';
    if (me.stage === 'OUT') return me.first ? 'first' : 'password';
    return me.stage === 'IN' ? 'in' : me.stage === 'CODE' ? 'code' : 'phone';
  });

  constructor() {
    if (!this.staff.me()) void this.load();
    effect(() => {
      if (this.step() === 'phone' && !this.phone()) untracked(() => void this.askForPhone());
    });
  }

  protected async load(): Promise<void> {
    this.trouble.set('');
    try {
      await this.staff.load();
    } catch (e) {
      this.trouble.set(why(e));
    }
  }

  protected signIn(event: Event): void {
    void this.form.send(event, async (v) =>
      this.took(await this.server.send<Me>('POST', '/api/staff/sign-in', { email: v.text('email'), password: v.secret('password') })),
    );
  }

  protected first(event: Event): void {
    void this.form.send(event, async (v) =>
      this.took(
        await this.server.send<Me>('POST', '/api/staff/first', {
          code: v.text('code'),
          name: v.text('name'),
          email: v.text('email'),
          password: v.secret('password'),
        }),
      ),
    );
  }

  protected code(event: Event): void {
    void this.form.send(event, async (v) =>
      this.took(await this.server.send<Me>('POST', '/api/staff/code', { code: v.text('code') })),
    );
  }

  protected async sample(): Promise<void> {
    this.form.busy.set(true);
    try {
      this.took(await this.server.send<Me>('POST', '/api/staff/sample'));
    } catch (e) {
      this.form.general.set(why(e));
    } finally {
      this.form.busy.set(false);
    }
  }

  protected useSpare(spare: boolean): void {
    this.form.clear();
    this.spare.set(spare);
  }

  protected async startAgain(): Promise<void> {
    this.form.clear();
    this.spare.set(false);
    try {
      await this.staff.signOut();
    } catch (e) {
      this.form.general.set(why(e));
    }
  }

  protected async askForPhone(): Promise<void> {
    if (this.asking) return;
    this.asking = true;
    this.trouble.set('');
    try {
      this.phone.set(await this.server.send<Phone>('POST', '/api/staff/phone', {}));
    } catch (e) {
      this.trouble.set(why(e));
    } finally {
      this.asking = false;
    }
  }

  /** After the spare codes: the server already counts the phone, so this is signed in. */
  protected async finish(): Promise<void> {
    await this.load();
    this.codes.set(null);
    this.phone.set(null);
    this.onward();
  }

  private took(me: Me): void {
    this.form.clear();
    this.spare.set(false);
    this.staff.took(me);
    this.onward();
  }

  private onward(): void {
    if (this.staff.signedIn()) void this.router.navigateByUrl(backTo(this.back()), { replaceUrl: true });
  }
}
