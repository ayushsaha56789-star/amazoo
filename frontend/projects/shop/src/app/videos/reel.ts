import { isPlatformServer } from '@angular/common';
import {
  afterNextRender,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  inject,
  input,
  PLATFORM_ID,
  signal,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { Icon, isZero, type Reel as ReelView, Rupees, Sentence } from 'ui';

import { Shop } from '../core/shop';
import { Film, mayStart, type Mode } from './film';
import { T } from '../words/t';

/** It plays while at least this much of it is on the screen. */
const SEEN = 0.6;

/** One video of the feed, and the product next to it. */
@Component({
  selector: 'shop-reel',
  imports: [RouterLink, Icon, Rupees, Film, T, Sentence],
  templateUrl: './reel.html',
  styleUrl: './reel.css',
})
export class Reel {
  readonly reel = input.required<ReelView>();
  /** The one in front of the person. Its picture grows into the product page. */
  readonly here = input(false);
  readonly first = input(false);

  protected readonly shop = inject(Shop);
  protected readonly server = isPlatformServer(inject(PLATFORM_ID));
  private readonly frame = viewChild.required<ElementRef<HTMLElement>>('frame');

  private readonly share = signal(0);
  /** Stopped by the person, or never started because they asked for calm. */
  protected readonly stopped = signal(!this.server && !mayStart());
  protected readonly at = signal(0);
  protected readonly mode = computed<Mode>(() =>
    !this.share() ? 'off' : this.share() >= SEEN && !this.stopped() ? 'on' : 'still',
  );
  protected readonly isZero = isZero;

  constructor() {
    const destroyed = inject(DestroyRef);
    afterNextRender(() => {
      const watch = new IntersectionObserver(
        (all) => {
          const { isIntersecting, intersectionRatio } = all[all.length - 1];
          this.share.set(isIntersecting ? intersectionRatio : 0);
          if (!isIntersecting) this.stopped.set(!mayStart());
        },
        { threshold: [0, SEEN] },
      );
      watch.observe(this.frame().nativeElement);
      destroyed.onDestroy(() => watch.disconnect());
    });
  }

  protected toggle(): void {
    this.stopped.update((s) => !s);
  }
}
