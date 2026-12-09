import { isPlatformBrowser } from '@angular/common';
import { afterNextRender, Component, computed, effect, inject, Injector, PLATFORM_ID, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Sentence, type SellerSignUp } from 'ui';

import { Account } from '../core/account';
import { Refused } from '../core/api';
import { Wrong } from '../core/orders';
import { Sellers } from '../core/sellers';
import { Shop } from '../core/shop';
import { placedOn } from '../orders/when';
import { injectWords, T, Tx } from '../words/t';
import { type Typed, wrongs } from './checks';

/** The boxes of the form, in the order they are on the page: the first one that is wrong gets the focus. */
const BOXES = [
  'shownName',
  'businessName',
  'contactName',
  'pan',
  'gstin',
  'address',
  'town',
  'state',
  'pin',
  'holder',
  'account',
  'accountAgain',
  'ifsc',
] as const;
type Box = (typeof BOXES)[number];

const EMPTY: Typed = {
  shownName: '',
  businessName: '',
  contactName: '',
  pan: '',
  gstin: '',
  address: '',
  town: '',
  state: '',
  pin: '',
  holder: '',
  account: '',
  accountAgain: '',
  ifsc: '',
};

/**
 * "Sell on Amazoo": a business applies to sell on the shop. It signs in with its mobile number first and has a
 * confirmed email address, as the link to the seller account comes by email. The form is checked here as the server
 * checks it: the PAN, the GSTIN with its last character, its PAN and its state, the IFSC and the account number,
 * typed twice. The owner of the shop reads every application and decides; nothing promises when.
 */
@Component({
  selector: 'shop-sell',
  imports: [RouterLink, Sentence, T, Tx],
  template: `
    <div class="in page">
      <h1 class="d" tabindex="-1">{{ 'Sell on {shop}' | t: { shop: shopName() } }}</h1>
      <p class="lead">
        {{
          'Businesses with a GSTIN may apply to sell their products here. We read every application, and email you what we decided.'
            | t
        }}
      </p>
      @let p = page();
      @if (!p) {
        @if (failed(); as f) {
          <p class="err" role="status">{{ f | tx }}</p>
        }
      } @else if (!p.signedIn) {
        <div class="panel lone" animate.enter="rise">
          <p class="h">{{ 'Please sign in first.' | t }}</p>
          <p class="m">{{ 'We know sellers by their mobile number, as we know shoppers.' | t }}</p>
          <a class="btn p" routerLink="/account">{{ 'Sign in' | t }}</a>
        </div>
      } @else if (received()) {
        <div class="panel lone" role="status" animate.enter="rise">
          <p class="h">{{ 'Application received' | t }}</p>
          <p class="m">{{ 'Thank you. We read it, and email you at {email} when we have decided.' | t: { email: p.email } }}</p>
        </div>
      } @else if (open(); as o) {
        <div class="panel lone" animate.enter="rise">
          @if (o.status === 'APPROVED') {
            <p class="h">{{ 'Your application was approved' | t }}</p>
            <p class="m">
              <ui-t
                [text]="
                  'We emailed a link to {email}. Open it to set up your seller account. It works for 3 days: if it no longer works, ask us for a new one on the {0}.'
                    | t: { email: o.email }
                "
                ><ng-template><a class="lk" routerLink="/help">{{ 'help page' | t }}</a></ng-template></ui-t
              >
            </p>
          } @else {
            <p class="h">{{ 'Your application is waiting' | t }}</p>
            <p class="m">{{ 'We read it, and email you at {email} when we have decided.' | t: { email: o.email } }}</p>
          }
        </div>
      } @else if (!p.email) {
        <div class="panel lone" animate.enter="rise">
          <p class="h">{{ 'Please add your email address first.' | t }}</p>
          <p class="m">{{ 'The link to your seller account comes by email. Add the address on your account page.' | t }}</p>
          <a class="btn p" routerLink="/account">{{ 'Your account' | t }}</a>
        </div>
      } @else {
        @let s = said();
        <form class="panel form" novalidate (submit)="$event.preventDefault(); send()" animate.enter="rise">
          <p class="m">
            <ui-t
              [text]="'We call you on {mobile} and email you at {email}. To change them, go to {0}.' | t: { mobile: p.mobile, email: p.email }"
              ><ng-template><a class="lk" routerLink="/account">{{ 'your account' | t }}</a></ng-template></ui-t
            >
          </p>

          <h2 class="h">{{ 'The business' | t }}</h2>
          <div class="field">
            <label class="l" for="sell-shownName">{{ 'Name shoppers see' | t }}</label>
            <input
              #shownName
              id="sell-shownName"
              class="field-in"
              autocomplete="organization"
              maxlength="60"
              [value]="typed().shownName"
              (input)="type('shownName', shownName.value)"
              [attr.aria-invalid]="s['shownName'] ? true : null"
              aria-describedby="sell-shownName-hint sell-shownName-said"
            />
            <p class="m small" id="sell-shownName-hint">
              {{ 'On the pages of your products. No web or email addresses, no phone numbers.' | t }}
            </p>
            <p class="err said" id="sell-shownName-said">{{ s['shownName'] | tx }}</p>
          </div>
          <div class="field">
            <label class="l" for="sell-businessName">{{ 'Name of the business, as the GST certificate has it' | t }}</label>
            <input
              #businessName
              id="sell-businessName"
              class="field-in"
              maxlength="100"
              [value]="typed().businessName"
              (input)="type('businessName', businessName.value)"
              [attr.aria-invalid]="s['businessName'] ? true : null"
              aria-describedby="sell-businessName-said"
            />
            <p class="err said" id="sell-businessName-said">{{ s['businessName'] | tx }}</p>
          </div>
          <div class="field">
            <label class="l" for="sell-contactName">{{ 'Name of who we talk to' | t }}</label>
            <input
              #contactName
              id="sell-contactName"
              class="field-in"
              autocomplete="name"
              maxlength="80"
              [value]="typed().contactName"
              (input)="type('contactName', contactName.value)"
              [attr.aria-invalid]="s['contactName'] ? true : null"
              aria-describedby="sell-contactName-said"
            />
            <p class="err said" id="sell-contactName-said">{{ s['contactName'] | tx }}</p>
          </div>
          <div class="two">
            <div class="field">
              <label class="l" for="sell-pan">{{ 'PAN of the business' | t }}</label>
              <input
                #pan
                id="sell-pan"
                class="field-in code"
                autocomplete="off"
                autocapitalize="characters"
                spellcheck="false"
                [value]="typed().pan"
                (input)="type('pan', pan.value)"
                [attr.aria-invalid]="s['pan'] ? true : null"
                aria-describedby="sell-pan-said"
              />
              <p class="err said" id="sell-pan-said">{{ s['pan'] | tx }}</p>
            </div>
            <div class="field">
              <label class="l" for="sell-gstin">GSTIN</label>
              <input
                #gstin
                id="sell-gstin"
                class="field-in code"
                autocomplete="off"
                autocapitalize="characters"
                spellcheck="false"
                [value]="typed().gstin"
                (input)="type('gstin', gstin.value)"
                [attr.aria-invalid]="s['gstin'] ? true : null"
                aria-describedby="sell-gstin-said"
              />
              <p class="err said" id="sell-gstin-said">{{ s['gstin'] | tx }}</p>
            </div>
          </div>

          <h2 class="h">{{ 'Where the courier picks up' | t }}</h2>
          <div class="field">
            <label class="l" for="sell-address">{{ 'Address' | t }}</label>
            <input
              #address
              id="sell-address"
              class="field-in"
              autocomplete="street-address"
              maxlength="200"
              [value]="typed().address"
              (input)="type('address', address.value)"
              [attr.aria-invalid]="s['address'] ? true : null"
              aria-describedby="sell-address-said"
            />
            <p class="err said" id="sell-address-said">{{ s['address'] | tx }}</p>
          </div>
          <div class="three">
            <div class="field">
              <label class="l" for="sell-town">{{ 'Town or city' | t }}</label>
              <input
                #town
                id="sell-town"
                class="field-in"
                autocomplete="address-level2"
                maxlength="60"
                [value]="typed().town"
                (input)="type('town', town.value)"
                [attr.aria-invalid]="s['town'] ? true : null"
                aria-describedby="sell-town-said"
              />
              <p class="err said" id="sell-town-said">{{ s['town'] | tx }}</p>
            </div>
            <div class="field">
              <label class="l" for="sell-state">{{ 'State' | t }}</label>
              <select
                #state
                id="sell-state"
                class="field-in pick"
                (change)="type('state', state.value)"
                [attr.aria-invalid]="s['state'] ? true : null"
                aria-describedby="sell-state-said"
              >
                <option value="" [selected]="!typed().state">{{ 'Choose…' | t }}</option>
                @for (st of p.states; track st.code) {
                  <option [value]="st.name" [selected]="st.name === typed().state">{{ st.name }}</option>
                }
              </select>
              <p class="err said" id="sell-state-said">{{ s['state'] | tx }}</p>
            </div>
            <div class="field">
              <label class="l" for="sell-pin">{{ 'PIN code' | t }}</label>
              <input
                #pin
                id="sell-pin"
                class="field-in"
                inputmode="numeric"
                autocomplete="postal-code"
                [value]="typed().pin"
                (input)="type('pin', pin.value)"
                [attr.aria-invalid]="s['pin'] ? true : null"
                aria-describedby="sell-pin-said"
              />
              <p class="err said" id="sell-pin-said">{{ s['pin'] | tx }}</p>
            </div>
          </div>

          <h2 class="h">{{ 'Where we pay you' | t }}</h2>
          <div class="field">
            <label class="l" for="sell-holder">{{ 'Name on the bank account' | t }}</label>
            <input
              #holder
              id="sell-holder"
              class="field-in"
              maxlength="100"
              [value]="typed().holder"
              (input)="type('holder', holder.value)"
              [attr.aria-invalid]="s['holder'] ? true : null"
              aria-describedby="sell-holder-said"
            />
            <p class="err said" id="sell-holder-said">{{ s['holder'] | tx }}</p>
          </div>
          <div class="two">
            <div class="field">
              <label class="l" for="sell-account">{{ 'Account number' | t }}</label>
              <input
                #account
                id="sell-account"
                class="field-in"
                inputmode="numeric"
                autocomplete="off"
                [value]="typed().account"
                (input)="type('account', account.value)"
                [attr.aria-invalid]="s['account'] ? true : null"
                aria-describedby="sell-account-said"
              />
              <p class="err said" id="sell-account-said">{{ s['account'] | tx }}</p>
            </div>
            <div class="field">
              <label class="l" for="sell-accountAgain">{{ 'Account number again' | t }}</label>
              <input
                #accountAgain
                id="sell-accountAgain"
                class="field-in"
                inputmode="numeric"
                autocomplete="off"
                [value]="typed().accountAgain"
                (input)="type('accountAgain', accountAgain.value)"
                [attr.aria-invalid]="s['accountAgain'] ? true : null"
                aria-describedby="sell-accountAgain-said"
              />
              <p class="err said" id="sell-accountAgain-said">{{ s['accountAgain'] | tx }}</p>
            </div>
          </div>
          <div class="field narrow">
            <label class="l" for="sell-ifsc">{{ 'IFSC of the branch' | t }}</label>
            <input
              #ifsc
              id="sell-ifsc"
              class="field-in code"
              autocomplete="off"
              autocapitalize="characters"
              spellcheck="false"
              [value]="typed().ifsc"
              (input)="type('ifsc', ifsc.value)"
              [attr.aria-invalid]="s['ifsc'] ? true : null"
              aria-describedby="sell-ifsc-said"
            />
            <p class="err said" id="sell-ifsc-said">{{ s['ifsc'] | tx }}</p>
          </div>

          <p class="m small">
            <ui-t
              [text]="
                'We use these details to decide, to pick up your parcels and to pay you. We show shoppers only the name they see. The {0} says what we keep and for how long.'
                  | t
              "
              ><ng-template><a class="lk" routerLink="/privacy">{{ 'privacy page' | t }}</a></ng-template></ui-t
            >
          </p>
          <div class="go">
            <button class="btn p" type="submit" [disabled]="busy()">{{ 'Send the application' | t }}</button>
          </div>
          @if (wrong(); as w) {
            <p class="err" role="status">{{ w | tx }}</p>
          }
        </form>
      }

      @if (past().length) {
        <section class="panel past" aria-labelledby="sell-past" animate.enter="rise">
          <h2 class="h" id="sell-past">{{ 'Your applications' | t }}</h2>
          <ul>
            @for (a of past(); track a.appliedAt) {
              <li>
                <p>
                  <strong>{{ a.shownName }}</strong>, {{ a.businessName }}, GSTIN {{ a.gstin }}
                </p>
                <p class="m small">
                  {{ 'Sent {day}.' | t: { day: placedOn(a.appliedAt) } }}
                  @switch (a.status) {
                    @case ('WAITING') {
                      {{ 'Waiting for an answer.' | t }}
                    }
                    @case ('APPROVED') {
                      {{ 'Approved on {day}.' | t: { day: placedOn(a.decidedAt!) } }}
                    }
                    @case ('REFUSED') {
                      {{ 'Not approved on {day}.' | t: { day: placedOn(a.decidedAt!) } }}
                    }
                    @case ('STOPPED') {
                      {{ 'Stopped on {day}.' | t: { day: placedOn(a.decidedAt!) } }}
                    }
                  }
                </p>
                @if (a.reason) {
                  <p class="why">{{ a.reason }}</p>
                }
              </li>
            }
          </ul>
        </section>
      }
    </div>
  `,
  styles: `
    .page {
      display: grid;
      gap: 20px;
      align-content: start;
      padding-block: clamp(24px, 5vw, 56px);
    }
    .page > * {
      max-width: 760px;
    }
    h1,
    h2,
    p {
      margin: 0;
    }
    .lone {
      display: grid;
      gap: 12px;
      justify-items: start;
      width: min(100%, 480px);
    }
    .form {
      display: grid;
      gap: 16px;
    }
    .form h2 {
      margin-top: 8px;
    }
    .field {
      display: grid;
      gap: 6px;
      align-content: start;
      min-width: 0;
    }
    .two,
    .three {
      display: grid;
      gap: 16px;
    }
    @media (min-width: 640px) {
      .two {
        grid-template-columns: 1fr 1fr;
      }
      .three {
        grid-template-columns: 2fr 2fr 1fr;
      }
      .narrow {
        max-width: calc(50% - 8px);
      }
    }
    .code {
      text-transform: uppercase;
      letter-spacing: 0.04em;
    }
    .pick {
      appearance: auto;
      padding-right: 8px;
    }
    .said,
    .small {
      font-size: 14px;
      line-height: 20px;
    }
    .said:empty {
      display: none;
    }
    .go {
      display: flex;
      flex-wrap: wrap;
      gap: 8px 12px;
    }
    .past {
      display: grid;
      gap: 12px;
    }
    .past ul {
      list-style: none;
      margin: 0;
      padding: 0;
      display: grid;
      gap: 16px;
    }
    .past li {
      display: grid;
      gap: 4px;
    }
    .why {
      white-space: pre-line;
    }
  `,
})
export class SellScreen {
  protected readonly account = inject(Account);
  private readonly sellers = inject(Sellers);
  private readonly shop = inject(Shop);
  private readonly injector = inject(Injector);
  private readonly words = injectWords();

  protected readonly shopName = computed(() => this.shop.info()?.name ?? 'the shop');
  /** What the server said; nothing until it has. */
  protected readonly page = signal<SellerSignUp | null>(null);
  protected readonly failed = signal('');
  /** Set once an application was sent from this page. */
  protected readonly received = signal(false);

  /** The application that is waiting or approved, if any: there is no form then. */
  protected readonly open = computed(() =>
    this.page()?.applications.find((a) => a.status === 'WAITING' || a.status === 'APPROVED'),
  );
  /** The applications that were refused or stopped, with why. */
  protected readonly past = computed(() =>
    (this.page()?.applications ?? []).filter((a) => a.status === 'REFUSED' || a.status === 'STOPPED'),
  );

  protected readonly typed = signal<Typed>(EMPTY);
  protected readonly busy = signal(false);
  /** What is wrong with each box, such as {pan: "…"}. */
  protected readonly said = signal<Readonly<Record<string, string>>>({});
  protected readonly wrong = signal('');

  protected readonly placedOn = placedOn;

  constructor() {
    if (!isPlatformBrowser(inject(PLATFORM_ID))) return;
    // signing in or out on another page, or in another tab, changes what this page shows
    effect(() => {
      this.account.signedIn();
      void this.load();
    });
  }

  protected type(box: Box, value: string): void {
    this.typed.update((t) => ({ ...t, [box]: value }));
    if (this.said()[box]) this.said.update(({ [box]: _, ...rest }) => rest);
  }

  protected async send(): Promise<void> {
    const page = this.page();
    if (this.busy() || !page) return;
    this.wrong.set('');
    const found = wrongs(this.typed(), page.states);
    if (Object.keys(found).length) {
      this.said.set(found);
      this.focus(BOXES.find((b) => found[b]));
      return;
    }
    this.busy.set(true);
    this.said.set({});
    try {
      this.page.set(await this.sellers.apply(this.typed()));
      this.typed.set(EMPTY);
      this.received.set(true);
      afterNextRender(() => document.querySelector<HTMLElement>('h1')?.focus(), { injector: this.injector });
    } catch (e) {
      const fields = e instanceof Wrong ? e.fields : {};
      const boxes = BOXES.filter((b) => fields[b]);
      if (boxes.length) {
        this.said.set(fields);
        this.focus(boxes[0]);
      } else {
        this.wrong.set(
          Object.values(fields)[0] ?? (e instanceof Refused ? e.message : this.words.t('That did not work. Please try again.')),
        );
        if (e instanceof Wrong && (fields['phone'] || fields['email'])) void this.load();
      }
    } finally {
      this.busy.set(false);
    }
  }

  private async load(): Promise<void> {
    try {
      this.page.set(await this.sellers.page());
      this.failed.set('');
    } catch (e) {
      this.failed.set(e instanceof Refused ? e.message : this.words.t('That did not work. Please try again.'));
    }
  }

  private focus(box: string | undefined): void {
    if (!box) return;
    afterNextRender(() => document.getElementById(`sell-${box}`)?.focus(), { injector: this.injector });
  }
}
