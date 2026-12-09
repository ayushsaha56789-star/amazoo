import { Location } from '@angular/common';
import {
  afterRenderEffect,
  Component,
  computed,
  DestroyRef,
  DOCUMENT,
  ElementRef,
  inject,
  input,
  linkedSignal,
  untracked,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { calm } from 'ui';

import { Pages } from '../core/pages';
import { type Feed, Shop } from '../core/shop';
import { Reel } from './reel';
import { T } from '../words/t';

const STEPS: Record<string, number> = { ArrowDown: 1, PageDown: 1, ArrowUp: -1, PageUp: -1 };

/** How many videos before the end the next ones are fetched. */
const EARLY = 3;

/** One video fills the screen. The next one is one swipe, one turn of the wheel or one key away. */
@Component({
  selector: 'shop-videos',
  imports: [RouterLink, Reel, T],
  template: `
    @if (list().length) {
      <div #scroller class="feed" tabindex="0" role="region" [attr.aria-label]="'Product videos' | t" (scroll)="scrolled()">
        <h1 class="unseen" tabindex="-1">{{ 'Product videos' | t }}</h1>
        @for (r of list(); track r.card.slug; let i = $index) {
          <shop-reel [reel]="r" [here]="i === at()" [first]="i === 0" />
        }
      </div>
    } @else {
      <div class="in plain">
        <h1 class="d" tabindex="-1">{{ 'Product videos' | t }}</h1>
        <p class="m">{{ 'No product has a video yet.' | t }}</p>
        <a class="btn p" routerLink="/">{{ 'Go to the shop' | t }}</a>
      </div>
    }
  `,
  styleUrls: ['../pages/plain.css', './videos.css'],
  host: { '(document:keydown)': 'key($event)' },
})
export class Videos {
  readonly feed = input.required<Feed>();
  /** The product the address names. */
  readonly film = input<string>();

  private readonly shop = inject(Shop);
  private readonly location = inject(Location);
  private readonly document = inject(DOCUMENT);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly scroller = viewChild<ElementRef<HTMLElement>>('scroller');

  /** What was there when the page opened, and what has come since. */
  private readonly shown = linkedSignal(() => this.feed());
  protected readonly list = computed(() => this.shown().reels);
  /** The video in front of the person. */
  protected readonly at = linkedSignal(() => {
    const film = this.film();
    return Math.max(0, this.feed().reels.findIndex((r) => r.card.slug === film));
  });
  private busy = false;

  constructor() {
    const pages = inject(Pages);
    afterRenderEffect({
      write: () => {
        this.feed();
        const at = untracked(this.at);
        this.scroller()?.nativeElement.scrollTo({ top: this.top(at), behavior: 'instant' });
      },
    });
    // the picture goes back to where it came from
    inject(DestroyRef).onDestroy(() => pages.film.set(this.list()[this.at()]?.card.slug ?? null));
  }

  protected scrolled(): void {
    const feed = this.scroller()?.nativeElement;
    if (!feed) return;
    const middle = feed.scrollTop + feed.clientHeight / 2;
    const at = Math.max(0, this.reels().filter((r) => r.offsetTop <= middle).length - 1);
    if (at === this.at()) return;
    this.at.set(at);
    this.remember();
    this.more();
  }

  protected key(e: KeyboardEvent): void {
    const step = STEPS[e.key];
    const feed = this.scroller()?.nativeElement;
    if (!step || !feed || e.defaultPrevented || e.altKey || e.ctrlKey || e.metaKey || e.shiftKey) return;
    e.preventDefault();
    const to = this.at() + step;
    const next = this.reels()[to];
    if (!next) return;
    // the keyboard goes along, otherwise the next Tab would lead back
    const along = this.reels().some((r) => r.contains(this.document.activeElement));
    feed.scrollTo({ top: this.top(to), behavior: calm() ? 'instant' : 'smooth' });
    if (along) next.querySelector('button')?.focus({ preventScroll: true });
  }

  private reels(): HTMLElement[] {
    return [...this.host.querySelectorAll<HTMLElement>('shop-reel')];
  }

  private top(at: number): number {
    return this.reels()[at]?.offsetTop ?? 0;
  }

  /** The address names this video, and whoever comes back finds the same ones before and after it. */
  private remember(): void {
    const { start, pages } = this.shown();
    this.location.replaceState(`/videos/${this.list()[this.at()].card.slug}`, '', {
      ...(this.location.getState() as object),
      start,
      pages,
    });
  }

  private async more(): Promise<void> {
    const shown = this.shown();
    if (this.busy || !shown.more || this.at() < shown.reels.length - EARLY) return;
    this.busy = true;
    try {
      const next = await this.shop.videos(shown.start, shown.pages + 1);
      if (this.shown() !== shown) return;
      this.shown.set(next);
      this.remember();
    } catch {
      // the next swipe asks again
    } finally {
      this.busy = false;
    }
  }
}
