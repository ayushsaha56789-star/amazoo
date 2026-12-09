import { Component, computed, inject, input } from '@angular/core';

import { Words } from './words';

/** One star in a square of 24, the same drawing for the empty and the filled ones. */
export const STAR = 'M12 3.2l2.7 5.6 6.1.8-4.5 4.2 1.1 6.1L12 17l-5.4 2.9 1.1-6.1-4.5-4.2 6.1-.8z';

/**
 * Stars from 0 to 5, filled as far as the number goes: 4.3 fills four and a third. People who cannot see them hear
 * "4.3 out of 5 stars". The size follows the words around them, or --star-size.
 */
@Component({
  selector: 'ui-stars',
  template: `
    <span class="row" aria-hidden="true">
      @for (i of five; track i) {
        <svg viewBox="0 0 24 24"><path [attr.d]="STAR" /></svg>
      }
    </span>
    <span class="row on" aria-hidden="true" [style.clip-path]="clip()">
      @for (i of five; track i) {
        <svg viewBox="0 0 24 24"><path [attr.d]="STAR" /></svg>
      }
    </span>
  `,
  host: { role: 'img', '[attr.aria-label]': 'label()' },
  styles: `
    :host {
      --size: var(--star-size, 1.1em);
      display: inline-grid;
      flex: none;
      vertical-align: -0.15em;
      line-height: 0;
    }
    .row {
      grid-area: 1 / 1;
      display: flex;
      gap: 1px;
    }
    svg {
      width: var(--size);
      height: var(--size);
      fill: none;
      stroke: var(--bold);
      stroke-width: 1.5;
      stroke-linejoin: round;
    }
    /* a warm orange that reads on the paper by day and on the dark blue at night */
    .on svg {
      fill: var(--star, light-dark(#c2410c, #fb923c));
      stroke: var(--star, light-dark(#c2410c, #fb923c));
    }
  `,
})
export class Stars {
  /** 0 to 5; a share of a star, such as 4.3, fills that share. */
  readonly stars = input.required<number>();

  protected readonly five = [1, 2, 3, 4, 5];
  protected readonly STAR = STAR;

  private readonly words = inject(Words);

  protected readonly label = computed(() => {
    const n = Math.round(Math.min(5, Math.max(0, this.stars())) * 10) / 10;
    return n === 1 ? this.words.t('1 out of 5 star') : this.words.t('{n} out of 5 stars', { n });
  });

  /** The filled row shows as far as the number goes; the gaps between the stars count as part of the stars. */
  protected readonly clip = computed(() => {
    const share = Math.min(5, Math.max(0, this.stars())) / 5;
    return `inset(0 ${(100 - share * 100).toFixed(2)}% 0 0)`;
  });
}
