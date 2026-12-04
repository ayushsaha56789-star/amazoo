import { Component, inject, signal } from '@angular/core';
import type { RegisteredText, TextRegistration, TextRegistrationText } from 'ui';
import { Messages } from 'ui';

import { textName } from '../complaints/words';
import { copy, Field, FormState } from '../core/forms';
import { Server, why } from '../core/server';
import { when } from '../core/time';
import { channelState, recipient, REGISTRATION_NAMES } from './words';

const API = '/api/admin/shop-details/texts';

/**
 * The texts of the shop as the owner registers them on a DLT platform: the words of each to copy there, and the IDs the
 * platform gives back, written here. Above, how sending goes: whether texts and emails leave, what waits, and the last
 * troubles. The keys of the SMS and email services are never here: they are only set on the server. Only the owner
 * comes here.
 */
@Component({
  selector: 'admin-texts-page',
  imports: [Field],
  template: `
    <div class="in page">
      <h1 class="d">Texts and emails</h1>
      <p class="m intro">
        The shop sends texts to shoppers' phones: their sign-in codes, how their orders and
        complaints go, and the one message a shopper asks for when something is back in stock. Who
        added an email address to their account gets the same as an email. The keys of the SMS and
        email services are never written here: whoever runs the server sets them there.
      </p>
      @if (trouble(); as said) {
        <p class="err" role="alert">{{ said }}</p>
      } @else if (page(); as p) {
        <section class="panel" aria-labelledby="sending">
          <h2 class="h" id="sending">How sending goes</h2>
          <dl class="facts">
            <div>
              <dt>Texts</dt>
              <dd>{{ channel(p.sending, 'sms') }}</dd>
            </div>
            <div>
              <dt>Emails</dt>
              <dd>{{ channel(p.sending, 'email') }}</dd>
            </div>
            @if (p.sending.onlyTo.length) {
              <div>
                <dt>Until the shop opens, only to</dt>
                <dd>{{ numbers(p.sending.onlyTo) }}</dd>
              </div>
            }
            <div>
              <dt>Waiting now</dt>
              <dd>{{ p.sending.waiting }}</dd>
            </div>
            <div>
              <dt>Sent in the last 24 hours</dt>
              <dd>{{ p.sending.sent }}</dd>
            </div>
            <div>
              <dt>Not sent in the last 24 hours</dt>
              <dd>{{ p.sending.given }}</dd>
            </div>
          </dl>
          @if (p.sending.troubles.length) {
            <h3 class="sub" id="troubles">The last troubles</h3>
            <ul class="lines" aria-labelledby="troubles">
              @for (t of p.sending.troubles; track $index) {
                <li>
                  <span class="m">
                    {{ when(t.at) }} · {{ t.channel === 'email' ? 'Email' : 'Text' }} to
                    {{ to(t.to) }} ·
                    {{ name(t.purpose) }}
                  </span>
                  <span>{{ t.trouble }}</span>
                  <span [class.err]="t.given" [class.m]="!t.given">
                    {{ t.given ? 'Given up: it is not sent' : 'It is tried again' }}
                  </span>
                </li>
              }
            </ul>
          }
        </section>

        <section class="register" aria-labelledby="dlt">
          <h2 class="h" id="dlt">Registering the texts</h2>
          <div class="m intro">
            <p>
              In India a business may only send texts it registered first, word for word, on a DLT
              platform, such as the one of Jio, Airtel, Vi or BSNL. The SMS service you sign up with
              shows you the way. There:
            </p>
            <ol>
              <li>
                Register the shop as a business, a "principal entity". The platform gives it an ID,
                most often of 19 digits.
              </li>
              <li>
                Register a sender ID, a "header", such as AMAZOO: phones show it as who the text is
                from.
              </li>
              <li>
                Register each text below as a content template of the kind it says, with its words
                copied exactly,
                {{ '{#var#}' }} and all. Each gets a template ID.
              </li>
            </ol>
            <p>
              Write the IDs here. A text without its ID is not sent: it is held for a few hours, and
              goes out at its next try if its ID is here by then. When the name of the shop changes,
              the words of every text change with it: register them again, and write the new IDs.
            </p>
          </div>
          <form class="form wide" novalidate aria-labelledby="dlt" (submit)="save($event)">
            <admin-field
              label="Sender ID"
              name="header"
              hint="3 to 11 capital letters or digits, most often 6 letters, such as AMAZOO."
              [value]="p.header"
              [maxlength]="20"
              [plain]="true"
              [error]="form.at('header')"
            />
            <admin-field
              label="ID of the business"
              name="entity"
              inputmode="numeric"
              hint="The ID of the principal entity on the DLT platform: only digits, most often 19."
              [value]="p.entity"
              [maxlength]="40"
              [plain]="true"
              [error]="form.at('entity')"
            />
            @for (t of p.texts; track t.key) {
              <div class="text" role="group" [attr.aria-labelledby]="'text-' + t.key">
                <h3 class="sub" [id]="'text-' + t.key">{{ t.title }}</h3>
                <p class="state">
                  <span class="m">Kind of template: {{ t.type }} · </span>
                  <span [class.err]="t.state === 'CHANGED'" [class.m]="t.state !== 'CHANGED'">{{
                    states[t.state]
                  }}</span>
                </p>
                <p class="words code">{{ t.words }}</p>
                <p class="hint">A shopper gets, for example: {{ t.example }}</p>
                <div>
                  <button
                    type="button"
                    class="btn s"
                    [attr.aria-label]="'Copy the words of ' + t.title"
                    (click)="copyWords(t)"
                  >
                    Copy the words
                  </button>
                </div>
                <admin-field
                  label="Template ID"
                  inputmode="numeric"
                  [name]="t.key"
                  [value]="t.templateId"
                  [maxlength]="40"
                  [plain]="true"
                  [error]="form.at(t.key)"
                />
              </div>
            }
            @if (form.general(); as said) {
              <p class="err" role="alert">{{ said }}</p>
            }
            <div><button class="btn p" [disabled]="form.busy()">Save the IDs</button></div>
          </form>
        </section>
      } @else {
        <p class="m" role="status">Asking the server.</p>
      }
    </div>
  `,
  styles: `
    .intro,
    .wide {
      width: min(100%, 680px);
    }
    .intro {
      display: grid;
      gap: 8px;
    }
    .intro p,
    .intro ol {
      margin: 0;
    }
    .intro ol {
      display: grid;
      gap: 4px;
      padding-left: 22px;
    }
    .panel,
    .register {
      display: grid;
      gap: 16px;
      align-content: start;
    }
    .panel h2,
    .register h2 {
      margin: 0;
    }
    .sub {
      margin: 0;
      font-size: 16px;
      line-height: 24px;
      font-weight: 600;
    }
    .lines {
      display: grid;
      gap: 8px;
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .lines li {
      display: grid;
      gap: 2px;
      padding: 8px 12px;
      border-radius: var(--radius);
      border: 1px solid var(--line);
      overflow-wrap: anywhere;
    }
    .text {
      display: grid;
      gap: 10px;
      padding-top: 16px;
      border-top: 1px solid var(--line);
    }
    .state {
      margin: 0;
      font-size: 14px;
      line-height: 20px;
    }
    .words {
      margin: 0;
      padding: 10px 12px;
      border-radius: var(--radius);
      background: var(--s1);
      white-space: pre-wrap;
      overflow-wrap: anywhere;
      user-select: all;
    }
  `,
})
export class TextsPage {
  private readonly server = inject(Server);
  private readonly messages = inject(Messages);

  protected readonly page = signal<TextRegistration | null>(null);
  protected readonly trouble = signal('');
  protected readonly form = new FormState();
  protected readonly states = REGISTRATION_NAMES;
  protected readonly channel = channelState;
  protected readonly when = when;
  protected readonly name = textName;
  protected readonly to = recipient;

  constructor() {
    void this.load();
  }

  protected numbers(list: readonly string[]): string {
    return list.map(recipient).join(', ');
  }

  protected copyWords(text: RegisteredText): void {
    void copy(this.messages, text.words, `The words of "${text.title}" are`);
  }

  protected async save(event: Event): Promise<void> {
    const texts = this.page()?.texts ?? [];
    const done = await this.form.send(event, async (v) => {
      // the server takes out the spaces, and says what is wrong field by field
      const text: TextRegistrationText = {
        header: v.text('header'),
        entity: v.text('entity'),
        templateIds: Object.fromEntries(texts.map((t) => [t.key, v.text(t.key)])),
      };
      this.page.set(await this.server.send<TextRegistration>('PUT', API, text));
    });
    if (done) this.messages.say('The IDs of the texts are saved.');
  }

  private async load(): Promise<void> {
    try {
      this.page.set(await this.server.get<TextRegistration>(API));
    } catch (e) {
      this.trouble.set(why(e));
    }
  }
}
