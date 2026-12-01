import { Component, computed, input } from '@angular/core';

import type { Picture } from './api.types';

/** A photo in the smallest size that is sharp here. Its own colour fills the place until it has loaded. */
@Component({
  selector: 'ui-photo',
  template: `
    @let p = picture();
    <img
      [attr.sizes]="sizes()"
      [attr.srcset]="set()"
      [attr.loading]="first() ? 'eager' : 'lazy'"
      [attr.fetchpriority]="first() ? 'high' : null"
      [src]="path(middle())"
      [width]="p.width"
      [height]="p.height"
      [alt]="quiet() ? '' : p.alt"
      decoding="async"
    />
  `,
  host: { '[style.background-color]': 'picture().tone' },
  styles: `
    :host {
      display: block;
      overflow: hidden;
      border-radius: var(--radius);
      aspect-ratio: 1;
    }
    img {
      width: 100%;
      height: 100%;
      object-fit: cover;
    }
    @media (prefers-color-scheme: dark) {
      img {
        filter: brightness(0.92);
      }
    }
  `,
})
export class Photo {
  readonly picture = input.required<Picture>();
  readonly sizes = input('100vw');
  /** Loaded at once, for photos that are seen first. */
  readonly first = input(false);
  /** Without a description, where the words next to the photo already say it. */
  readonly quiet = input(false);

  protected readonly middle = computed(
    () => this.picture().widths.find((w) => w >= 640) ?? Math.max(...this.picture().widths),
  );
  protected readonly set = computed(() =>
    this.picture()
      .widths.map((w) => `${this.path(w)} ${w}w`)
      .join(', '),
  );

  protected path(width: number): string {
    return `/media/${this.picture().id}/${width}.webp`;
  }
}
