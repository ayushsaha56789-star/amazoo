import { isPlatformBrowser } from '@angular/common';
import { afterNextRender, Component, computed, DOCUMENT, inject, PLATFORM_ID, signal } from '@angular/core';

type Look = 'device' | 'light' | 'dark';

const NEXT: Record<Look, Look> = { device: 'light', light: 'dark', dark: 'device' };
const SAY: Record<Look, string> = {
  device: 'Colours: same as your device',
  light: 'Colours: light',
  dark: 'Colours: dark',
};
/* the moon, the sun, and a circle half dark for "whatever the device says" */
const DRAW: Record<Look, string> = {
  device: 'M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18',
  light:
    'M8 12a4 4 0 1 0 8 0a4 4 0 1 0-8 0M12 2.5v2M12 19.5v2M2.5 12h2M19.5 12h2M5.3 5.3l1.4 1.4M17.3 17.3l1.4 1.4M5.3 18.7l1.4-1.4M17.3 6.7l1.4-1.4',
  dark: 'M20 14.6A8.4 8.4 0 0 1 9.4 4a8.4 8.4 0 1 0 10.6 10.6z',
};

/**
 * Light, dark, or whatever the device says: one round button that goes round the three.
 * The choice is kept on this device. A line in index.html puts it back before the first paint, so nothing flashes.
 */
@Component({
  selector: 'ui-theme',
  template: `
    <button type="button" class="ib" [attr.aria-label]="say()" [title]="say()" (click)="next()">
      @for (l of [look()]; track l) {
        <svg viewBox="0 0 24 24" aria-hidden="true">
          <path [attr.d]="draw()" />
          @if (l === 'device') {
            <path class="half" d="M12 3a9 9 0 0 1 0 18z" />
          }
        </svg>
      }
    </button>
  `,
  styles: `
    :host {
      display: inline-grid;
      flex: none;
    }
    button {
      width: var(--tap);
      height: var(--tap);
      border-radius: var(--round);
    }
    svg {
      width: 20px;
      height: 20px;
      fill: none;
      stroke: currentColor;
      stroke-width: 2;
      stroke-linecap: round;
      stroke-linejoin: round;
      animation: turn var(--t-move) var(--ease);
    }
    .half {
      fill: currentColor;
      stroke: none;
    }
    @keyframes turn {
      from {
        opacity: 0;
        transform: rotate(-90deg) scale(0.6);
      }
    }
  `,
})
export class Theme {
  private readonly document = inject(DOCUMENT);
  private readonly browser = isPlatformBrowser(inject(PLATFORM_ID));
  protected readonly look = signal<Look>('device');
  protected readonly say = computed(() => SAY[this.look()]);
  protected readonly draw = computed(() => DRAW[this.look()]);

  constructor() {
    afterNextRender(() => {
      const kept = this.read();
      if (kept !== 'device') {
        this.look.set(kept);
        this.paint(kept);
      }
    });
  }

  protected next(): void {
    const look = NEXT[this.look()];
    this.look.set(look);
    this.paint(look);
    try {
      if (look === 'device') localStorage.removeItem('theme');
      else localStorage.setItem('theme', look);
    } catch {
      /* private windows may say no; the choice then lasts until the page closes */
    }
  }

  private read(): Look {
    try {
      const kept = localStorage.getItem('theme');
      return kept === 'light' || kept === 'dark' ? kept : 'device';
    } catch {
      return 'device';
    }
  }

  /** The page's colours, and the colour of the browser's own bar on phones. */
  private paint(look: Look): void {
    if (!this.browser) return;
    const root = this.document.documentElement;
    root.style.colorScheme = look === 'device' ? '' : look;
    const bar = look === 'device' ? null : getComputedStyle(this.document.body).backgroundColor;
    for (const meta of this.document.querySelectorAll<HTMLMetaElement>('meta[name="theme-color"]')) {
      meta.dataset['was'] ??= meta.content;
      meta.content = bar ?? meta.dataset['was'];
    }
  }
}
