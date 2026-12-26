import { afterNextRender, Component, ElementRef, inject, Injector, input, output, signal, viewChild } from '@angular/core';
import { type Arrival, type Place, Sentence } from 'ui';

import { Refused } from '../core/api';
import { Pin } from '../core/pin';
import { Shop } from '../core/shop';
import { Where } from '../core/where';
import { T, Tx, injectWords } from '../words/t';

/** The day it arrives, and where. The PIN code can be changed in place. */
@Component({
  selector: 'shop-pin-box',
  imports: [T, Sentence, Tx],
  template: `
    @if (editing()) {
      <form novalidate (submit)="$event.preventDefault(); check(code.value.trim())">
        <label class="l" for="pin">{{ 'PIN code' | t }}</label>
        <input
          #code
          id="pin"
          class="field-in"
          inputmode="numeric"
          maxlength="6"
          autocomplete="postal-code"
          [value]="place().pin"
          [attr.aria-invalid]="error() ? true : null"
          [attr.aria-describedby]="error() ? 'pin-error' : null"
        />
        <button class="btn s" [disabled]="busy()">{{ 'Check' | t }}</button>
      </form>
      <p class="err" id="pin-error" role="status">{{ error() | tx }}</p>
    } @else {
      <span
        ><ui-t [text]="'Arrives {0} in {name} {pin}' | t: { name: place().name, pin: place().pin }"><ng-template><b>{{ arrival().label | tx }}</b></ng-template></ui-t></span
      >
      <button #change type="button" class="lk" (click)="edit()">{{ 'Change' | t }}</button>
    }
  `,
  styles: `
    /* the day and the place on the left, in even lines however narrow the screen, and "Change" always at the right */
    :host {
      display: grid;
      grid-template-columns: minmax(0, 1fr) auto;
      gap: 0 12px;
      align-items: center;
      min-height: 56px;
    }
    :host > span {
      text-wrap: pretty;
    }
    form,
    .err {
      grid-column: 1 / -1;
    }
    form {
      display: flex;
      gap: 8px;
      align-items: center;
      padding-block: 6px;
    }
    input {
      width: 120px;
      height: 44px;
    }
    .err:empty {
      display: none;
    }
  `,
})
export class PinBox {
  private readonly words = injectWords();

  readonly place = input.required<Place>();
  readonly arrival = input.required<Arrival>();
  /** The person gave another PIN code that we deliver to. */
  readonly changed = output<void>();

  private readonly shop = inject(Shop);
  private readonly pin = inject(Pin);
  private readonly where = inject(Where);
  private readonly injector = inject(Injector);
  private readonly code = viewChild<ElementRef<HTMLInputElement>>('code');
  private readonly change = viewChild<ElementRef<HTMLButtonElement>>('change');

  protected readonly editing = signal(false);
  protected readonly busy = signal(false);
  protected readonly error = signal('');

  protected edit(): void {
    this.error.set('');
    this.editing.set(true);
    this.afterwards(() => this.code()?.nativeElement.select());
  }

  protected async check(code: string): Promise<void> {
    if (!/^[1-9]\d{5}$/.test(code)) return this.refuse(this.words.t('A PIN code has 6 digits.'));
    this.busy.set(true);
    try {
      const place = await this.shop.place(code);
      this.pin.keep(code);
      // "Deliver to" at the top of the page names the new place at once
      this.where.place.set(place);
      this.changed.emit();
      this.editing.set(false);
      this.afterwards(() => this.change()?.nativeElement.focus({ preventScroll: true }));
    } catch (e) {
      this.refuse(e instanceof Refused ? e.message : this.words.t('We cannot reach the shop. Check your connection and try again.'));
    } finally {
      this.busy.set(false);
    }
  }

  private refuse(why: string): void {
    this.error.set(why);
    this.code()?.nativeElement.focus();
  }

  private afterwards(run: () => void): void {
    afterNextRender({ write: run }, { injector: this.injector });
  }
}
