import { Component, computed, inject, signal } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import type { Invitation, Me } from 'ui';

import { Field, FormState } from '../core/forms';
import { Refused, Server, why } from '../core/server';
import { Staff } from '../core/staff';

/**
 * The page of a link from an owner: /invitation#token. Somebody new chooses a password here, and somebody who forgot
 * theirs a new one. The token stays after the # sign, which browsers never send to any server.
 */
@Component({
  selector: 'admin-invitation-page',
  imports: [Field, RouterLink],
  template: `
    <div class="door">
      <div class="card">
      <span class="mark" aria-hidden="true"><svg viewBox="0 0 24 24"><path d="M6 8h12M6 12h12M6 16h7" /></svg></span>
      @if (invitation(); as i) {
        <h1 class="d">{{ i.joining ? 'Welcome, ' + i.name : 'A new password for ' + i.name }}</h1>
        <p>{{ intro() }}</p>
        <form class="form" novalidate (submit)="accept($event)">
          <input type="email" name="username" autocomplete="username" [value]="i.email" hidden />
          <admin-field
            label="Choose a password"
            name="password"
            type="password"
            autocomplete="new-password"
            hint="At least 12 letters. Three or four words are strong and easy to remember."
            [plain]="true"
            [first]="true"
            [error]="form.at('password')"
          />
          @if (form.general(); as said) {
            <p class="err" role="alert">{{ said }}</p>
          }
          <div><button class="btn p" [disabled]="form.busy()">Save the password</button></div>
        </form>
      } @else if (gone()) {
        <h1 class="d">This link does not work any more</h1>
        <p>A link works once, for 3 days. Please ask an owner of the shop for a new one.</p>
        <div><a class="btn" routerLink="/sign-in">Sign in</a></div>
      } @else if (trouble()) {
        <h1 class="d">Your link</h1>
        <p class="err" role="alert">{{ trouble() }}</p>
        <div><button class="btn p" type="button" (click)="read()">Try again</button></div>
      } @else {
        <h1 class="d">Your link</h1>
        <p class="m" role="status">Asking the server.</p>
      }
      </div>
    </div>
  `,
})
export class InvitationPage {
  private readonly server = inject(Server);
  private readonly staff = inject(Staff);
  private readonly router = inject(Router);
  private readonly token = inject(ActivatedRoute).snapshot.fragment ?? '';

  protected readonly form = new FormState();
  protected readonly invitation = signal<Invitation | null>(null);
  protected readonly gone = signal(false);
  protected readonly trouble = signal('');

  protected readonly intro = computed(() => {
    const i = this.invitation();
    if (!i) return '';
    if (i.joining) {
      return 'Choose a password for the admin website of the shop. Then you set up an app on your phone that gives the codes for signing in. It takes two minutes.';
    }
    return i.newPhone
      ? 'Choose a new password. Then you set up the app for the codes on your new phone. The old phone stops giving codes.'
      : 'Choose a new password. Then you sign in with it and the code from your phone, as before.';
  });

  constructor() {
    void this.read();
  }

  protected async read(): Promise<void> {
    this.trouble.set('');
    if (!this.token) return this.gone.set(true);
    try {
      this.invitation.set(await this.server.send<Invitation>('POST', '/api/staff/invitation', { token: this.token }));
    } catch (e) {
      if (e instanceof Refused && (e.status === 404 || e.status === 422)) this.gone.set(true);
      else this.trouble.set(why(e));
    }
  }

  protected accept(event: Event): void {
    void this.form.send(event, async (v) => {
      const me = await this.server.send<Me>('POST', '/api/staff/invitation/accept', {
        token: this.token,
        password: v.secret('password'),
      });
      this.staff.took(me);
      // the next steps are those of signing in; the used link leaves the history of the browser
      await this.router.navigateByUrl('/sign-in', { replaceUrl: true });
    });
  }
}
