import { Component, computed, input } from '@angular/core';
import { encode } from 'uqr';

/** A square code that phone apps scan. Always black on white with a wide edge, also in dark mode, so every app reads it. */
@Component({
  selector: 'admin-qr',
  template: `
    <svg [attr.viewBox]="box()" role="img" [attr.aria-label]="label()" shape-rendering="crispEdges">
      <rect [attr.width]="size()" [attr.height]="size()" fill="#fff" />
      <path [attr.d]="path()" fill="#000" />
    </svg>
  `,
  styles: `
    :host {
      display: block;
      width: 224px;
      max-width: 100%;
    }
    svg {
      display: block;
      width: 100%;
      height: auto;
      border-radius: var(--radius);
    }
  `,
})
export class Qr {
  readonly text = input.required<string>();
  readonly label = input.required<string>();

  private readonly code = computed(() => encode(this.text(), { ecc: 'M', border: 4 }));
  protected readonly size = computed(() => this.code().size);
  protected readonly box = computed(() => `0 0 ${this.size()} ${this.size()}`);
  protected readonly path = computed(() =>
    this.code()
      .data.flatMap((row, y) => row.map((dark, x) => (dark ? `M${x} ${y}h1v1h-1z` : '')))
      .join(''),
  );
}
