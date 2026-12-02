import { Component, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import type { Phone, Spares } from 'ui';
import { Messages } from 'ui';

import { Field, FormState } from '../core/forms';
import { Server, why } from '../core/server';
import { ROLE_NAMES, Staff } from '../core/staff';
import { PhoneSetup } from '../sign-in/phone-setup';
import { SpareCodes } from '../sign-in/spare-codes';

type Open = 'password' | 'spares' | 'phone' | null;

/** The person's own account: a new password, new spare codes, a new phone, and signing out. One thing at a time. */
@Component({
  selector: 'admin-account-page',
  imports: [Field, PhoneSetup, SpareCodes],
  template: `
    <div class="in page">
      <h1 class="d">Your account</h1>
      @if (staff.me(); as me) {
        <dl class="panel facts">
          <div>
            <dt>Name</dt>
            <dd>{{ me.name }}</dd>
          </div>
          <div>
            <dt>E-mail address</dt>
            <dd>{{ me.email }}</dd>
          </div>
          <div>
            <dt>May work on</dt>
            <dd>{{ work() }}</dd>
          </div>
        </dl>
      }

      <section class="stack" aria-labelledby="password-title">
        <h2 class="h" id="password-title">Password</h2>
        @if (open() === 'password') {
          <form class="form" novalidate (submit)="changePassword($event)">
            <input type="email" name="username" autocomplete="username" [value]="email()" hidden />
            <admin-field
              label="Your password now"
              name="now"
              type="password"
              autocomplete="current-password"
              [plain]="true"
              [first]="true"
              [error]="form.at('now')"
            />
            <admin-field
              label="The new password"
              name="next"
              type="password"
              autocomplete="new-password"
              hint="At least 12 letters. Three or four words are strong and easy to remember."
              [plain]="true"
              [error]="form.at('next')"
            />
            @if (form.general(); as said) {
              <p class="err" role="alert">{{ said }}</p>
            }
            <div class="row">
              <button class="btn p" [disabled]="form.busy()">Save the new password</button>
              <button class="btn" type="button" (click)="show(null)">Cancel</button>
            </div>
          </form>
        } @else {
          <p class="m">A new password signs you out on every other device.</p>
          <div><button class="btn" type="button" (click)="show('password')">Change the password</button></div>
        }
      </section>

      <section class="stack" aria-labelledby="spares-title">
        <h2 class="h" id="spares-title">Spare codes</h2>
        @if (codes(); as list) {
          <admin-spare-codes [codes]="list" (done)="show(null)" />
        } @else if (open() === 'spares') {
          <form class="form" novalidate (submit)="newSpares($event)">
            <input type="email" name="username" autocomplete="username" [value]="email()" hidden />
            <admin-field
              label="Your password"
              name="password"
              type="password"
              autocomplete="current-password"
              [plain]="true"
              [first]="true"
              [error]="form.at('password')"
            />
            @if (form.general(); as said) {
              <p class="err" role="alert">{{ said }}</p>
            }
            <div class="row">
              <button class="btn p" [disabled]="form.busy()">Make new spare codes</button>
              <button class="btn" type="button" (click)="show(null)">Cancel</button>
            </div>
          </form>
        } @else {
          <p class="m">{{ sparesLeft() }} New ones take the place of all the old ones.</p>
          <div><button class="btn" type="button" (click)="show('spares')">Make new spare codes</button></div>
        }
      </section>

      <section class="stack" aria-labelledby="phone-title">
        <h2 class="h" id="phone-title">Phone</h2>
        @if (phone(); as p) {
          <admin-phone-setup [phone]="p" (done)="moved($event)" />
          <div><button class="btn" type="button" (click)="show(null)">Cancel</button></div>
        } @else if (open() === 'phone') {
          <form class="form" novalidate (submit)="newPhone($event)">
            <input type="email" name="username" autocomplete="username" [value]="email()" hidden />
            <admin-field
              label="Your password"
              name="password"
              type="password"
              autocomplete="current-password"
              [plain]="true"
              [first]="true"
              [error]="form.at('password')"
            />
            @if (form.general(); as said) {
              <p class="err" role="alert">{{ said }}</p>
            }
            <div class="row">
              <button class="btn p" [disabled]="form.busy()">Next</button>
              <button class="btn" type="button" (click)="show(null)">Cancel</button>
            </div>
          </form>
        } @else {
          <p class="m">
            A new phone? Move the codes to it. The old phone keeps working until the new one has shown a right code.
          </p>
          <div><button class="btn" type="button" (click)="show('phone')">Move to a new phone</button></div>
        }
      </section>

      <section class="stack" aria-labelledby="out-title">
        <h2 class="h" id="out-title">Sign out</h2>
        <p class="m">On a computer that others use too, sign out when you are done.</p>
        <div><button class="btn" type="button" (click)="signOut()">Sign out</button></div>
      </section>
    </div>
  `,
})
export class AccountPage {
  protected readonly staff = inject(Staff);
  private readonly server = inject(Server);
  private readonly messages = inject(Messages);
  private readonly router = inject(Router);

  protected readonly form = new FormState();
  protected readonly open = signal<Open>(null);
  protected readonly codes = signal<string[] | null>(null);
  protected readonly phone = signal<Phone | null>(null);

  protected readonly email = computed(() => this.staff.me()?.email ?? '');
  protected readonly work = computed(() => (this.staff.me()?.roles ?? []).map((r) => ROLE_NAMES[r]).join(', ') || 'Only reading');
  protected readonly sparesLeft = computed(() => {
    const left = this.staff.me()?.spares ?? 0;
    return left === 1 ? '1 spare code is left.' : `${left} spare codes are left.`;
  });

  protected show(open: Open): void {
    this.form.clear();
    this.codes.set(null);
    this.phone.set(null);
    this.open.set(open);
  }

  protected changePassword(event: Event): void {
    void this.form.send(event, async (v) => {
      await this.server.send('POST', '/api/staff/password', { now: v.secret('now'), next: v.secret('next') });
      this.show(null);
      this.messages.say('The new password is saved. Every other device is signed out.');
    });
  }

  protected newSpares(event: Event): void {
    void this.form.send(event, async (v) => {
      const spares = await this.server.send<Spares>('POST', '/api/staff/spares', { password: v.secret('password') });
      this.show(null);
      this.codes.set(spares.codes);
      await this.staff.load();
    });
  }

  protected newPhone(event: Event): void {
    void this.form.send(event, async (v) => {
      const phone = await this.server.send<Phone>('POST', '/api/staff/phone', { password: v.secret('password') });
      this.show(null);
      this.phone.set(phone);
    });
  }

  protected async moved(codes: string[]): Promise<void> {
    this.show(null);
    this.codes.set(codes);
    this.messages.say('The codes now come from the new phone.');
    await this.staff.load().catch(() => undefined);
  }

  protected async signOut(): Promise<void> {
    try {
      await this.staff.signOut();
      await this.router.navigateByUrl('/sign-in');
    } catch (e) {
      this.messages.say(why(e));
    }
  }
}
