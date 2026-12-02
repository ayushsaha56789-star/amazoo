import { Component, computed, inject, input, output } from '@angular/core';
import { DomSanitizer } from '@angular/platform-browser';
import type { Phone, Spares } from 'ui';
import { Messages } from 'ui';

import { copy, Field, FormState } from '../core/forms';
import { Server } from '../core/server';
import { Qr } from './qr';

/**
 * Connects the app for the codes on a phone: scan the square or type the letters, then show one code from the app.
 * Only a right code makes the new phone count. Then come the spare codes.
 */
@Component({
  selector: 'admin-phone-setup',
  imports: [Field, Qr],
  template: `
    <ol class="steps">
      <li>
        <span class="n" aria-hidden="true">1</span>
        <p>
          Install an app for codes on your phone, if it has none yet: Google Authenticator, Microsoft Authenticator, 2FAS
          or any other.
        </p>
      </li>
      <li>
        <span class="n" aria-hidden="true">2</span>
        <div class="stack">
          <p>In the app, add an account and scan this square.</p>
          <admin-qr [text]="phone().address" label="Square code for the app" />
          <a class="btn here" [href]="open()">Add it to the app on this phone</a>
          <p class="hint">Cannot scan it? Type these letters into the app instead:</p>
          <p class="code letters">{{ phone().secret }}</p>
          <div><button class="btn s" type="button" (click)="copyLetters()">Copy the letters</button></div>
        </div>
      </li>
      <li>
        <span class="n" aria-hidden="true">3</span>
        <form class="form" novalidate (submit)="confirm($event)">
          <admin-field
            label="The 6 digits that the app shows now"
            name="code"
            autocomplete="one-time-code"
            inputmode="numeric"
            [maxlength]="6"
            [plain]="true"
            [error]="form.at('code')"
          />
          @if (form.general(); as said) {
            <p class="err" role="alert">{{ said }}</p>
          }
          <div><button class="btn p" [disabled]="form.busy()">Check</button></div>
        </form>
      </li>
    </ol>
  `,
  styles: `
    .steps {
      display: grid;
      gap: 24px;
    }
    li {
      display: grid;
      grid-template-columns: 28px minmax(0, 1fr);
      gap: 12px;
      align-items: start;
    }
    .n {
      margin-top: 1px;
      width: 24px;
      height: 24px;
    }
    .stack {
      display: grid;
      gap: 12px;
      justify-items: start;
    }
    .letters {
      font-size: 18px;
      line-height: 28px;
      overflow-wrap: anywhere;
    }
    .here {
      display: none;
    }
    @media (pointer: coarse) {
      .here {
        display: inline-flex;
      }
    }
  `,
})
export class PhoneSetup {
  /** What the server gave for the new phone. */
  readonly phone = input.required<Phone>();
  /** The phone shows right codes; these are the new spare codes. */
  readonly done = output<string[]>();

  private readonly server = inject(Server);
  private readonly messages = inject(Messages);
  private readonly sanitizer = inject(DomSanitizer);
  protected readonly form = new FormState();

  /** Phones open the app straight from the address that the square holds. */
  protected readonly open = computed(() =>
    this.phone().address.startsWith('otpauth://totp/')
      ? this.sanitizer.bypassSecurityTrustUrl(this.phone().address)
      : '',
  );

  protected confirm(event: Event): void {
    void this.form.send(event, async (values) => {
      const spares = await this.server.send<Spares>('POST', '/api/staff/phone/confirm', { code: values.text('code') });
      this.done.emit(spares.codes);
    });
  }

  protected copyLetters(): void {
    void copy(this.messages, this.phone().secret.replace(/\s/g, ''), 'The letters are');
  }
}
