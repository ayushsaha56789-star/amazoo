import { Component, inject, input, output } from '@angular/core';
import { Messages } from 'ui';

import { copy } from '../core/forms';

/** The spare codes, shown once. Each works one time in place of a code from the app. */
@Component({
  selector: 'admin-spare-codes',
  template: `
    <p>
      Each of these codes works once, in place of a code from the app: for a day when the phone is lost, broken or out of
      charge. Keep them away from the phone, on paper or in a password manager. They are shown only now.
    </p>
    <ul class="codes code" aria-label="Spare codes">
      @for (code of codes(); track code) {
        <li>{{ code }}</li>
      }
    </ul>
    <div class="row">
      <button class="btn p" type="button" (click)="done.emit()">Done, I kept them</button>
      <button class="btn" type="button" (click)="copyAll()">Copy</button>
    </div>
  `,
  styles: `
    :host {
      display: grid;
      gap: 16px;
      width: min(100%, 440px);
    }
    .codes {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(160px, 1fr));
      gap: 8px;
      padding: 16px;
      border: 1px dashed var(--bold);
      border-radius: var(--radius);
      font-size: 18px;
      line-height: 28px;
    }
  `,
})
export class SpareCodes {
  readonly codes = input.required<readonly string[]>();
  readonly done = output<void>();

  private readonly messages = inject(Messages);

  protected copyAll(): void {
    void copy(this.messages, this.codes().join('\n'), 'The spare codes are');
  }
}
