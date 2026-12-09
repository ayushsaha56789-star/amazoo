import { Component, type ElementRef, inject, input, output, signal, viewChild } from '@angular/core';

import { Icon } from './icon';
import { MessageBar } from './messages';
import { Words } from './words';

/** A panel over the page, from the side or on a phone from the bottom. Escape, "Back" and a tap beside it close it. */
@Component({
  selector: 'ui-sheet',
  imports: [Icon, MessageBar],
  template: `
    <dialog #panel [attr.aria-label]="name()" (click)="beside($event)" (close)="showing.set(false); closed.emit()">
      <div class="top">
        <h2 class="h">{{ name() }}</h2>
        <button class="ib" type="button" [attr.aria-label]="words.tx('Close')" (click)="close()"><ui-icon name="close" /></button>
      </div>
      <div class="mid"><ng-content /></div>
      <div class="foot"><ng-content select="[foot]" /></div>
      <!-- the page and its messages are behind the sheet while it is open, so the messages show in it too -->
      @if (showing()) {
        <ui-message-bar />
      }
    </dialog>
  `,
  styles: `
    dialog {
      position: fixed;
      inset: 0 0 0 auto;
      width: min(480px, 100%);
      height: 100dvh;
      max-width: none;
      max-height: none;
      margin: 0;
      padding: env(safe-area-inset-top, 0px) env(safe-area-inset-right, 0px) 0 0;
      border: 0;
      background: var(--s2);
      color: inherit;
      flex-direction: column;
      transform: translateX(100%);
      transition:
        transform var(--t-move) var(--ease),
        display var(--t-move) allow-discrete,
        overlay var(--t-move) allow-discrete;
    }
    dialog[open] {
      display: flex;
      transform: none;
    }
    @starting-style {
      dialog[open] {
        transform: translateX(100%);
      }
    }
    dialog::backdrop {
      background: #0008;
      opacity: 0;
      transition:
        opacity var(--t-message) ease-out,
        display var(--t-move) allow-discrete,
        overlay var(--t-move) allow-discrete;
    }
    dialog[open]::backdrop {
      opacity: 1;
    }
    @starting-style {
      dialog[open]::backdrop {
        opacity: 0;
      }
    }
    .top {
      display: flex;
      align-items: center;
      justify-content: space-between;
      padding: 8px 12px 8px 20px;
      border-bottom: 1px solid var(--line);
    }
    .mid {
      flex: 1;
      overflow-y: auto;
      overscroll-behavior: contain;
      padding: 0 20px;
    }
    .foot {
      border-top: 1px solid var(--line);
      padding: 12px 20px max(12px, env(safe-area-inset-bottom, 0px));
    }
    @media (max-width: 640px) {
      dialog {
        inset: auto 0 0;
        width: 100%;
        height: auto;
        max-height: calc(100dvh - 24px - env(safe-area-inset-top, 0px));
        padding: 0;
        border-radius: var(--radius-l) var(--radius-l) 0 0;
        transform: translateY(100%);
      }
      @starting-style {
        dialog[open] {
          transform: translateY(100%);
        }
      }
    }
  `,
})
export class Sheet {
  readonly name = input.required<string>();

  /** "Close", in the language the shop speaks. */
  protected readonly words = inject(Words);

  /** True from the first time it was opened, so nothing is drawn before that. */
  readonly used = signal(false);

  /**
   * True while it is open. Only then are the messages in it too: as soon as it slides away the page's own
   * messages can be seen again, and a message must not be there twice, nor be read out twice.
   */
  readonly showing = signal(false);

  /** It closed, whichever way: Escape, "Back", the close button or a tap beside it. */
  readonly closed = output<void>();

  private readonly panel = viewChild.required<ElementRef<HTMLDialogElement>>('panel');

  open(): void {
    this.used.set(true);
    this.showing.set(true);
    this.panel().nativeElement.showModal();
  }

  close(): void {
    // the messages leave the sheet at once, not when it is gone: from here on the page shows them, and only the page
    this.showing.set(false);
    this.panel().nativeElement.close();
  }

  /**
   * A tap beside the sheet, on the dim page, closes it; a tap in it is left to what was tapped. It gives back nothing
   * on purpose: when a handler in a template gives back false, Angular cancels the tap, and then the button of a form
   * in the sheet, such as "Apply" of the coupon in the cart, would send nothing.
   */
  protected beside(event: MouseEvent): void {
    if (event.target === this.panel().nativeElement) this.close();
  }
}
