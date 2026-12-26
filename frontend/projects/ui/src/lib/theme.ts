import { isPlatformBrowser } from '@angular/common';
import { afterNextRender, Component, computed, DOCUMENT, inject, PLATFORM_ID, signal } from '@angular/core';

import { Words } from './words';

/** "device" follows the device's light or dark; the others stay as chosen. "light" and "dark" are Day and Night. */
export type Look = 'device' | 'light' | 'dark';

interface Choice {
  look: Look;
  name: string;
  /** the page, the main colour and its partner, for the little sample of each look */
  paint: readonly [string, string, string];
  scheme: 'light' | 'dark' | '';
}

/* the colours of the samples; a website can give its own (the shop does, in its styles.css), the staff website keeps these */
const PAGE = 'var(--look-page, #ffffff)';
const DARK = 'var(--look-dark, #17102b)';
const DAY = 'var(--look-day, #5b2eff)';
const NIGHT = 'var(--look-night, #c8f526)';
const PARTNER = 'var(--look-good, #ff4d9d)';

const CHOICES: readonly Choice[] = [
  { look: 'device', name: 'Same as your device', paint: [PAGE, DAY, NIGHT], scheme: '' },
  { look: 'light', name: 'Day', paint: [PAGE, DAY, PARTNER], scheme: 'light' },
  { look: 'dark', name: 'Night', paint: [DARK, NIGHT, PARTNER], scheme: 'dark' },
];

const KNOWN = new Set<string>(CHOICES.map((c) => c.look));

/**
 * The colours of the website: the device's own light or dark, or Day or Night whatever the device says. One round
 * button opens a small panel of samples; the browser closes it again with Esc or a tap beside it. The choice is kept
 * on this device, and a line in index.html puts it back before the first paint, so nothing flashes.
 */
@Component({
  selector: 'ui-theme',
  template: `
    <button
      type="button"
      class="ib"
      popovertarget="looks"
      [attr.aria-label]="words.t('Colours: {look}', { look: words.t(chosen().name) })"
      [title]="words.t('Colours: {look}', { look: words.t(chosen().name) })"
    >
      <span class="dot" aria-hidden="true" [style.--a]="chosen().paint[1]" [style.--b]="chosen().paint[2]"></span>
    </button>
    <div id="looks" popover class="looks" role="group" [attr.aria-label]="words.t('Colours')">
      <p>{{ words.t('Colours') }}</p>
      @for (c of choices; track c.look) {
        <button type="button" [attr.aria-pressed]="look() === c.look" (click)="choose(c.look)">
          <span
            class="sample"
            aria-hidden="true"
            [class.half]="c.look === 'device'"
            [style.--p]="c.paint[0]"
            [style.--a]="c.paint[1]"
            [style.--b]="c.paint[2]"
          ></span>
          {{ words.t(c.name) }}
        </button>
      }
    </div>
  `,
  styles: `
    :host {
      display: inline-grid;
      flex: none;
    }
    .ib {
      width: var(--tap);
      height: var(--tap);
      border-radius: var(--round);
    }
    /* the button: a small ball in the look's two colours, which turns when the look changes */
    .dot {
      width: 22px;
      height: 22px;
      border-radius: 50%;
      background: conic-gradient(from 200deg, var(--a), var(--b), var(--a));
      box-shadow:
        0 0 0 2px var(--s2),
        0 0 0 3.5px color-mix(in oklab, var(--ink) 30%, transparent);
      animation: turn var(--t-move) var(--ease);
    }
    .looks {
      position: fixed;
      /* under the button: at the right end of the top bar, which is at most 1280px wide */
      inset: calc(var(--head) + 6px + env(safe-area-inset-top, 0px))
        max(var(--pr), calc((100vw - 1280px) / 2 + var(--pr) - 8px)) auto auto;
      margin: 0;
      width: min(260px, calc(100vw - 32px));
      padding: 10px;
      border: 2px solid var(--edge);
      border-radius: 20px;
      background: var(--s2);
      color: var(--ink);
      box-shadow: var(--hard);
      transform-origin: top right;
    }
    .looks:popover-open {
      display: grid;
      gap: 2px;
      animation: pop var(--t-chip) var(--ease);
    }
    p {
      padding: 6px 10px 8px;
      font-size: 13px;
      line-height: 18px;
      font-weight: 700;
      color: var(--mut);
    }
    .looks button {
      display: flex;
      align-items: center;
      gap: 12px;
      min-height: var(--tap);
      padding: 0 10px;
      border-radius: 14px;
      font-weight: 550;
      transition: background var(--t-press) ease-out;
    }
    .looks [aria-pressed='true'] {
      background: var(--acc);
      color: var(--on);
      font-weight: 750;
    }
    .sample {
      flex: none;
      width: 28px;
      height: 28px;
      border-radius: 50%;
      background:
        radial-gradient(circle at 70% 30%, var(--b) 0 22%, transparent 24%),
        linear-gradient(135deg, var(--p) 50%, var(--a) 50%);
      box-shadow: inset 0 0 0 1.5px var(--look-ring, #17102b);
    }
    .half {
      background: linear-gradient(135deg, var(--look-page, #fff) 50%, var(--look-dark, #17102b) 50%);
    }
    @media (hover: hover) {
      .looks button:not([aria-pressed='true']):hover {
        background: var(--s3);
      }
    }
    @keyframes turn {
      from {
        opacity: 0;
        transform: rotate(-120deg) scale(0.6);
      }
    }
  `,
})
export class Theme {
  private readonly document = inject(DOCUMENT);
  private readonly browser = isPlatformBrowser(inject(PLATFORM_ID));
  protected readonly words = inject(Words);
  protected readonly choices = CHOICES;
  protected readonly look = signal<Look>('device');
  protected readonly chosen = computed(() => CHOICES.find((c) => c.look === this.look()) ?? CHOICES[0]);

  constructor() {
    afterNextRender(() => {
      const kept = this.read();
      if (kept !== 'device') {
        this.look.set(kept);
        this.paint(kept);
      }
    });
  }

  protected choose(look: Look): void {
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
      return kept && KNOWN.has(kept) ? (kept as Look) : 'device';
    } catch {
      return 'device';
    }
  }

  /** The page's colours, and the colour of the browser's own bar on phones. */
  private paint(look: Look): void {
    if (!this.browser) return;
    const root = this.document.documentElement;
    const choice = CHOICES.find((c) => c.look === look) ?? CHOICES[0];
    root.style.colorScheme = choice.scheme;
    const bar = look === 'device' ? null : getComputedStyle(this.document.body).backgroundColor;
    // a colour for light and one for dark follow the choice; a single colour, as the shop's solid ink bar, stays
    for (const meta of this.document.querySelectorAll<HTMLMetaElement>('meta[name="theme-color"][media]')) {
      meta.dataset['was'] ??= meta.content;
      meta.content = bar ?? meta.dataset['was'];
    }
  }
}
