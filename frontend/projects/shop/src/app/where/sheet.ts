import { afterNextRender, afterRenderEffect, Component, DOCUMENT, type ElementRef, inject, Injector, signal, viewChild } from '@angular/core';
import { NavigationStart, Router } from '@angular/router';
import { Icon, Sentence, Sheet } from 'ui';

import { Refused } from '../core/api';
import { Pin } from '../core/pin';
import { Shop } from '../core/shop';
import { Where } from '../core/where';
import { T, Tx, injectWords } from '../words/t';

/**
 * Another place to deliver to, from "Deliver to" at the top of every page. The PIN code is checked as on a product's
 * page (product/pin-box.ts); once the shop delivers there the page loads again, so that every price and day on it is
 * for the new place, as it does when another language is chosen.
 */
@Component({
  selector: 'shop-where-sheet',
  imports: [Sheet, Icon, Sentence, T, Tx],
  template: `
    <ui-sheet #sheet [name]="'Where should we deliver?' | t" (closed)="where.asking.set(false)">
      @if (sheet.used()) {
        @if (where.place(); as p) {
          <p class="now">
            <ui-icon name="pin" />
            <span><ui-t [text]="'Prices and delivery days are for {0} now.' | t"><ng-template><b>{{ p.name }} {{ p.pin }}</b></ng-template></ui-t></span>
          </p>
        }
        <form novalidate (submit)="$event.preventDefault(); check(code.value.trim())">
          <label class="l" for="where-pin">{{ 'PIN code' | t }}</label>
          <div class="row">
            <input
              #code
              id="where-pin"
              class="field-in"
              inputmode="numeric"
              maxlength="6"
              autocomplete="postal-code"
              [value]="where.place()?.pin ?? ''"
              [attr.aria-invalid]="error() ? true : null"
              [attr.aria-describedby]="error() ? 'where-error' : 'where-how'"
            />
            <button class="btn p" [disabled]="busy()">{{ 'Check' | t }}</button>
          </div>
          <p class="err" id="where-error" role="status">{{ error() | tx }}</p>
          <p class="m" id="where-how">{{ 'Once we deliver there, the page shows the prices and days for that place.' | t }}</p>
        </form>
      }
    </ui-sheet>
  `,
  styles: `
    .now {
      display: flex;
      gap: 10px;
      align-items: flex-start;
      margin: 20px 0 24px;
      padding: 14px 16px;
      border-radius: var(--radius);
      background: var(--s3);
      line-height: 22px;
    }
    .now ui-icon {
      flex: none;
      width: 20px;
      height: 20px;
      margin-top: 1px;
      color: var(--acc);
    }
    /* the place and its PIN code stay together on one line */
    .now b {
      font-weight: 600;
      white-space: nowrap;
    }
    form {
      display: grid;
      gap: 8px;
      padding-bottom: 24px;
    }
    .row {
      display: flex;
      gap: 8px;
    }
    .row input {
      flex: 1;
      min-width: 0;
      max-width: 220px;
      letter-spacing: 0.06em;
    }
    .err {
      margin: 0;
    }
    .err:empty {
      display: none;
    }
    .m {
      margin: 4px 0 0;
      font-size: 14px;
      line-height: 20px;
    }
  `,
})
export class WhereSheet {
  private readonly words = injectWords();

  protected readonly where = inject(Where);
  private readonly shop = inject(Shop);
  private readonly pin = inject(Pin);
  private readonly document = inject(DOCUMENT);
  private readonly injector = inject(Injector);
  private readonly sheet = viewChild.required(Sheet);
  private readonly code = viewChild<ElementRef<HTMLInputElement>>('code');

  protected readonly busy = signal(false);
  protected readonly error = signal('');

  constructor() {
    afterRenderEffect(() => {
      if (this.where.asking()) {
        this.error.set('');
        this.sheet().open();
        afterNextRender({ write: () => this.code()?.nativeElement.select() }, { injector: this.injector });
      } else {
        this.sheet().close();
      }
    });
    inject(Router).events.subscribe((e) => e instanceof NavigationStart && this.where.asking.set(false));
  }

  protected async check(code: string): Promise<void> {
    if (this.busy()) return;
    if (!/^[1-9]\d{5}$/.test(code)) return this.refuse(this.words.t('A PIN code has 6 digits.'));
    if (code === this.where.place()?.pin) return this.where.asking.set(false);
    this.busy.set(true);
    try {
      await this.shop.place(code);
      this.pin.keep(code);
      this.document.location.reload();
    } catch (e) {
      this.busy.set(false);
      this.refuse(e instanceof Refused ? e.message : this.words.t('We cannot reach the shop. Check your connection and try again.'));
    }
  }

  private refuse(why: string): void {
    this.error.set(why);
    this.code()?.nativeElement.focus();
  }
}
