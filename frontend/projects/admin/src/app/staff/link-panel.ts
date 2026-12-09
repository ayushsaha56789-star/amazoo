import { Component, computed, inject, input, output } from '@angular/core';
import { Messages } from 'ui';

import { copy } from '../core/forms';

/** A new link for somebody, shown once. The owner sends it on, unless the website e-mailed it already. */
@Component({
  selector: 'admin-link-panel',
  template: `
    @if (emailed()) {
      <p>
        We e-mailed it to {{ name() }}. If it does not arrive, send it yourself, for example by WhatsApp. It works once,
        for 3 days, and is shown only now.
      </p>
    } @else {
      <p>
        Send it to {{ name() }} yourself, for example by WhatsApp or e-mail. It works once, for 3 days, and is shown only
        now.
      </p>
    }
    <p class="code address">{{ address() }}</p>
    <div class="row">
      <button class="btn p" type="button" (click)="copyLink()">Copy the link</button>
      <button class="btn" type="button" (click)="done.emit()">Done</button>
    </div>
  `,
  styles: `
    :host {
      display: grid;
      gap: 12px;
    }
    .address {
      padding: 12px;
      border: 1px dashed var(--bold);
      border-radius: var(--radius);
      overflow-wrap: anywhere;
      user-select: all;
    }
  `,
})
export class LinkPanel {
  readonly name = input.required<string>();
  readonly token = input.required<string>();
  /** The website e-mailed it already, as to a seller. */
  readonly emailed = input(false);
  readonly done = output<void>();

  private readonly messages = inject(Messages);
  protected readonly address = computed(() => `${location.origin}/invitation#${this.token()}`);

  protected copyLink(): void {
    void copy(this.messages, this.address(), 'The link is');
  }
}
