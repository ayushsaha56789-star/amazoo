import { afterNextRender, Component, ElementRef, inject, Injector, input, signal, viewChild } from '@angular/core';
import { type CartCoupon, Icon, Messages, rupees, Rupees, Sentence } from 'ui';

import { Cart } from '../core/cart';
import { T, Tx, injectWords } from '../words/t';

/** Each box on the page has ids of its own: the cart's drawer and the checkout may both show one. */
let boxes = 0;

/**
 * The coupon of the cart, in the cart and at the checkout. "Have a coupon code?" opens a box to type it in; a coupon
 * that is in the cart shows its rules and what it saves, or why it takes nothing off just now, such as when the things
 * cost too little for it, with a way to take it out. A code that is refused says why next to the box.
 */
@Component({
  selector: 'shop-cart-coupon',
  imports: [Icon, Rupees, T, Sentence, Tx],
  template: `
    @if (coupon(); as c) {
      <div class="has">
        <ui-icon class="tag" name="tag" />
        <div class="what">
          <p>
            <span class="unseen">{{ 'Coupon' | t }} </span><b class="code">{{ c.code }}</b>
          </p>
          <p class="m small">{{ c.rules | tx }}</p>
          @if (c.why) {
            <p class="warn small">{{ c.why | tx }}</p>
          } @else if (c.off) {
            <p><span class="saved">{{ 'You save {off}' | t: { off: (c.off | rupees) } }}</span></p>
          }
        </div>
        <button #remove class="lk" type="button" [disabled]="busy()" (click)="drop(c.code)">
          <ui-t [text]="'Remove{0}' | t"><ng-template><span class="unseen"> {{ 'the coupon {code}' | t: { code: c.code } }}</span></ng-template></ui-t>
        </button>
      </div>
    } @else if (typing()) {
      <form class="type" novalidate (submit)="$event.preventDefault(); apply()">
        <label class="l" [for]="id + '-code'">{{ 'Coupon code' | t }}</label>
        <div class="row">
          <input
            #box
            class="field-in"
            [id]="id + '-code'"
            autocomplete="off"
            autocapitalize="characters"
            spellcheck="false"
            maxlength="40"
            [value]="code()"
            (input)="code.set(box.value)"
            (keydown.escape)="close()"
            [attr.aria-invalid]="error() ? true : null"
            [attr.aria-describedby]="id + '-error'"
          />
          <button class="btn s" [disabled]="busy()">{{ 'Apply' | t }}</button>
        </div>
        <p class="err small" [id]="id + '-error'" role="status">{{ error() | tx }}</p>
        <button class="lk small" type="button" (click)="close()">{{ 'Cancel' | t }}</button>
      </form>
    } @else {
      <button #open class="lk ask" type="button" (click)="type()"><ui-icon name="tag" /> {{ 'Have a coupon code?' | t }}</button>
    }
  `,
  styles: `
    :host {
      display: block;
    }
    p {
      margin: 0;
    }
    .has {
      display: grid;
      grid-template-columns: auto 1fr auto;
      gap: 4px 10px;
      align-items: start;
      padding: 12px;
      border: 1px dashed var(--bold);
      border-radius: var(--radius);
    }
    .tag {
      margin-top: 2px;
      color: var(--acc);
    }
    .what {
      display: grid;
      gap: 4px;
      min-width: 0;
    }
    .code {
      letter-spacing: 0.04em;
      overflow-wrap: anywhere;
    }
    /* as big to press as every button, but in line with the code */
    .has .lk {
      margin-block: -10px;
    }
    .saved {
      display: inline-block;
      padding: 2px 8px;
      border-radius: var(--round);
      background: var(--pop);
      color: #1d1a16;
      font-size: 14px;
      font-weight: 600;
      line-height: 20px;
      font-variant-numeric: tabular-nums;
    }
    .warn {
      color: var(--sig);
      font-weight: 600;
    }
    .type {
      display: grid;
      gap: 6px;
      justify-items: start;
    }
    .row {
      display: flex;
      gap: 8px;
      width: 100%;
    }
    .row .field-in {
      flex: 1;
      min-width: 0;
      text-transform: uppercase;
      letter-spacing: 0.04em;
    }
    .row .btn {
      min-height: 48px;
    }
    /* an empty message takes no room, but is there, so that what comes into it is read out */
    .err:empty {
      display: block;
      height: 0;
    }
    .ask {
      gap: 6px;
    }
    .small {
      font-size: 14px;
      line-height: 20px;
    }
  `,
})
export class CouponBox {
  private readonly words = injectWords();

  private readonly cart = inject(Cart);
  private readonly messages = inject(Messages);
  private readonly injector = inject(Injector);
  private readonly openButton = viewChild<ElementRef<HTMLButtonElement>>('open');
  private readonly removeButton = viewChild<ElementRef<HTMLButtonElement>>('remove');
  private readonly box = viewChild<ElementRef<HTMLInputElement>>('box');

  /** The coupon of the cart, as the server said last, if it has one. */
  readonly coupon = input<CartCoupon | null | undefined>();

  protected readonly id = `coupon-${++boxes}`;
  protected readonly typing = signal(false);
  protected readonly code = signal('');
  protected readonly busy = signal(false);
  protected readonly error = signal('');

  protected type(): void {
    this.typing.set(true);
    this.error.set('');
    this.after(() => this.box()?.nativeElement.focus());
  }

  protected close(): void {
    this.typing.set(false);
    this.code.set('');
    this.error.set('');
    this.after(() => this.openButton()?.nativeElement.focus());
  }

  protected async apply(): Promise<void> {
    if (this.busy()) return;
    const code = this.code().replace(/\s+/g, '').toUpperCase();
    if (!code) {
      this.error.set(this.words.t('Type the code of your coupon.'));
      this.box()?.nativeElement.focus();
      return;
    }
    this.busy.set(true);
    this.error.set('');
    const refused = await this.cart.coupon(code);
    this.busy.set(false);
    if (refused) {
      this.error.set(refused);
      this.box()?.nativeElement.focus();
      return;
    }
    this.typing.set(false);
    this.code.set('');
    this.messages.say(this.applied(code));
    this.after(() => this.removeButton()?.nativeElement.focus());
  }

  /** Takes the coupon out, and says so with a way to put it back. */
  protected async drop(code: string): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    const refused = await this.cart.dropCoupon();
    this.busy.set(false);
    if (refused) {
      this.messages.say(refused);
      return;
    }
    this.messages.say(this.words.t('The coupon {code} was taken out.', { code }), { label: 'Undo', run: () => void this.back(code) });
    this.after(() => this.openButton()?.nativeElement.focus());
  }

  /** Undo: the coupon goes back in, if it still may. */
  private async back(code: string): Promise<void> {
    const refused = await this.cart.coupon(code);
    this.messages.say(refused || this.applied(code));
  }

  /** What the person hears once a coupon is in: what it saves, or what it needs first. */
  private applied(code: string): string {
    const c = this.cart.page()?.total.coupon;
    if (c?.code !== code) return this.words.t('The coupon {code} is in your cart.', { code });
    if (c.why) return this.words.t('The coupon {code} is in your cart. {why}', { code, why: c.why });
    return c.off ? this.words.t('The coupon {code} is in your cart. You save {off}.', { code, off: rupees(c.off) }) : this.words.t('The coupon {code} is in your cart.', { code });
  }

  private after(focus: () => void): void {
    afterNextRender(focus, { injector: this.injector });
  }
}
