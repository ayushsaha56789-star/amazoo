import { afterNextRender, Component, computed, type ElementRef, inject, input, linkedSignal, viewChild } from '@angular/core';

import type { Picture } from './api.types';
import { Words } from './words';

/** A photo in the smallest size that is sharp here. Its own colour fills the place until it has loaded. */
@Component({
  selector: 'ui-photo',
  template: `
    @let p = picture();
    <img
      #img
      [attr.sizes]="sizes()"
      [attr.srcset]="set()"
      [attr.loading]="first() ? 'eager' : 'lazy'"
      [attr.fetchpriority]="first() ? 'high' : null"
      [src]="path(middle())"
      [width]="p.width"
      [height]="p.height"
      [alt]="quiet() ? '' : words.tx(p.alt)"
      decoding="async"
      (load)="look(img)"
    />
  `,
  host: { '[style.background-color]': 'own() ?? picture().tone', '[class.own]': 'own() !== null' },
  styles: `
    /* Who places a photo can give it a stage (--stage): a soft tile of colour that the photo's white background melts
       into (--blend: multiply), so the thing itself stands on its own colour. --fit and --zoom shape the photo. */
    :host {
      display: block;
      position: relative;
      overflow: hidden;
      border-radius: var(--radius);
      aspect-ratio: 1;
      background-image: var(--stage, none);
      isolation: isolate;
    }
    img {
      width: 100%;
      height: 100%;
      object-fit: var(--fit, cover);
      mix-blend-mode: var(--blend, normal);
      transform: scale(var(--zoom, 1));
      transition: transform var(--t-move) var(--ease);
    }
    /* light-dark(), not the device's setting, so the colours chosen on the page count too */
    :host::after {
      content: '';
      position: absolute;
      inset: 0;
      background: var(--dim);
      pointer-events: none;
    }
    /* A photo that brings its own coloured backdrop (a white or light thing is photographed on colour, so it does not
       melt into white) is shown as it is: no stage under it, no melting, no dimming; the space around it, where the
       place is not square, takes the backdrop's colour. */
    :host(.own) {
      background-image: none;
    }
    :host(.own) img {
      mix-blend-mode: normal;
    }
    :host(.own)::after {
      background: none;
    }
  `,
})
export class Photo {
  readonly picture = input.required<Picture>();

  /** Words such as "Photo by Asha", in the language the shop speaks. */
  protected readonly words = inject(Words);
  readonly sizes = input('100vw');
  /** Loaded at once, for photos that are seen first. */
  readonly first = input(false);
  /** Without a description, where the words next to the photo already say it. */
  readonly quiet = input(false);

  /** The colour of the photo's own backdrop, once it has loaded; null for a white or light background. */
  protected readonly own = linkedSignal<Picture, string | null>({ source: this.picture, computation: () => null });
  private readonly img = viewChild.required<ElementRef<HTMLImageElement>>('img');

  protected readonly middle = computed(
    () => this.picture().widths.find((w) => w >= 640) ?? Math.max(...this.picture().widths),
  );
  protected readonly set = computed(() =>
    this.picture()
      .widths.map((w) => `${this.path(w)} ${w}w`)
      .join(', '),
  );

  constructor() {
    // A photo the server already put in the page may have loaded before the page woke up and heard it.
    afterNextRender(() => {
      const img = this.img().nativeElement;
      if (img.complete && img.naturalWidth > 0) this.look(img);
    });
  }

  protected path(width: number): string {
    return `/media/${this.picture().id}/${width}.webp`;
  }

  protected look(img: HTMLImageElement): void {
    this.own.set(backdrop(img));
  }
}

/** The colour in the photo's four corners when they share one clear colour, not white: the photo's own backdrop. */
function backdrop(img: HTMLImageElement): string | null {
  const n = 16;
  try {
    const canvas = document.createElement('canvas');
    canvas.width = canvas.height = n;
    const g = canvas.getContext('2d');
    if (!g || img.naturalWidth === 0) return null;
    g.drawImage(img, 0, 0, n, n);
    const data = g.getImageData(0, 0, n, n).data;
    const corners = [0, n - 1, n * (n - 1), n * n - 1].map((i) => [data[4 * i], data[4 * i + 1], data[4 * i + 2]]);
    const mean = [0, 1, 2].map((c) => Math.round(corners.reduce((sum, px) => sum + px[c], 0) / 4));
    const even = corners.every((px) => px.every((v, c) => Math.abs(v - mean[c]) <= 24));
    return even && Math.min(...mean) < 235 ? `rgb(${mean.join(' ')})` : null;
  } catch {
    return null; // a photo from another place that does not allow reading it: shown as before
  }
}
