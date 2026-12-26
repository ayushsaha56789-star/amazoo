import { Component, computed, input } from '@angular/core';

/** The drawings of both websites, each one line in a square of 24. */
const ICONS = {
  shop: 'M4 10h16v10H4zM3 10l2-6h14l2 6',
  play: 'M6 3h12v18H6zM10.5 9v6l4.5-3z',
  heart:
    'M12 20.5C7 16.6 3.5 13.5 3.5 9.4A4.6 4.6 0 0 1 8.1 4.8c1.7 0 3 .9 3.9 2.2.9-1.3 2.2-2.2 3.9-2.2a4.6 4.6 0 0 1 4.6 4.6c0 4.1-3.5 7.2-8.5 11.1z',
  box: 'M3 7l9-4 9 4v10l-9 4-9-4zM3 7l9 4 9-4M12 11v10',
  cart: 'M5 8h14l1 13H4zM8.5 8V7a3.5 3.5 0 0 1 7 0v1',
  person: 'M8 7.5a4 4 0 1 0 8 0a4 4 0 1 0-8 0M4.5 20.5a7.5 7.5 0 0 1 15 0',
  search: 'M4 11a7 7 0 1 0 14 0a7 7 0 1 0-14 0M16 16l5 5',
  mic: 'M9 6a3 3 0 0 1 6 0v5a3 3 0 0 1-6 0zM5 11a7 7 0 0 0 14 0M12 18v3',
  close: 'M6 6l12 12M18 6L6 18',
  back: 'M19 12H5M11 6l-6 6 6 6',
  plus: 'M12 5v14M5 12h14',
  minus: 'M5 12h14',
  bin: 'M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v5M14 11v5',
  van: 'M14 17V6H2v11h3M9 17h6M19 17h2v-4.5L18 9h-4M5 17a2 2 0 1 0 4 0a2 2 0 1 0-4 0M15 17a2 2 0 1 0 4 0a2 2 0 1 0-4 0',
  tick: 'M4 12.5l5.5 5.5L20 7',
  filter: 'M4 7h16M7 12h10M10 17h4',
  start: 'M8 5l11 7-11 7z',
  pause: 'M8.5 5v14M15.5 5v14',
  download: 'M12 4v11M7 10l5 5 5-5M5 20h14',
  talk: 'M4 5h16v11h-9l-5 4v-4H4z',
  star: 'M12 3.2l2.7 5.6 6.1.8-4.5 4.2 1.1 6.1L12 17l-5.4 2.9 1.1-6.1-4.5-4.2 6.1-.8z',
  tag: 'M3 3h8l10 10-8 8L3 11zM6 7.5a1.5 1.5 0 1 0 3 0a1.5 1.5 0 1 0-3 0',
  pin: 'M12 21s-7-6-7-11.5a7 7 0 0 1 14 0C19 15 12 21 12 21zM9.5 9.5a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0',
  down: 'M6 9l6 6 6-6',
  next: 'M9 5l7 7-7 7',
  undo: 'M9 14L4 9l5-5M4 9h10.5a5.5 5.5 0 0 1 0 11H11',
  /* a cube with a turn round it: the thing in 3D */
  turn: 'M12 2.5l6.5 3.25v7.5L12 16.5l-6.5-3.25v-7.5zM5.5 5.75L12 9l6.5-3.25M12 9v7.5M3.5 15.5c1 2.6 4.4 4.5 8.5 4.5s7.5-1.9 8.5-4.5M18.2 15.9l2.3-.4.4 2.3',
  /* the corners of a room around a cube: the thing where you are */
  room: 'M4 8V4h4M16 4h4v4M20 16v4h-4M8 20H4v-4M12 7.5l4 2v5l-4 2-4-2v-5zM8 9.5l4 2 4-2M12 11.5v5',
} as const;

export type IconName = keyof typeof ICONS;

@Component({
  selector: 'ui-icon',
  template: `<svg viewBox="0 0 24 24" aria-hidden="true"><path [attr.d]="d()" /></svg>`,
  styles: `
    :host {
      display: inline-grid;
      flex: none;
      width: 20px;
      height: 20px;
    }
    svg {
      width: 100%;
      height: 100%;
      /* a drawing that is filled in, like the heart of a saved thing, sets --fill */
      fill: var(--fill, none);
      stroke: currentColor;
      stroke-width: var(--stroke, 2);
      stroke-linecap: round;
      stroke-linejoin: round;
    }
  `,
})
export class Icon {
  readonly name = input.required<IconName>();
  protected readonly d = computed(() => ICONS[this.name()]);
}
