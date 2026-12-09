import { isPlatformServer } from '@angular/common';
import {
  afterNextRender,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  inject,
  input,
  linkedSignal,
  PLATFORM_ID,
  signal,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { type Clip, Icon } from 'ui';

import { Film, mayStart, type Mode } from '../videos/film';
import { T } from '../words/t';

/** It plays while at least this much of it is on the screen. */
const SEEN = 0.5;

/**
 * The video of the product, next to its photos. It plays by itself, without sound, while it is in sight, unless the
 * person asked their device for calm or to save data. A press on it, or on its button, stops it or plays it again.
 * Its link opens it big, among the other videos.
 */
@Component({
  selector: 'shop-moving',
  imports: [RouterLink, Icon, Film, T],
  template: `
    <div class="frame" #frame (click)="toggle()">
      @for (c of clips(); track c.id) {
        <shop-film [clip]="c" [mode]="mode()" sizes="(max-width: 640px) 36vw, 280px" />
      }
      <button
        class="ib"
        type="button"
        [hidden]="server"
        [attr.aria-label]="(stopped() ? ('Play the video of ' | t) : ('Stop the video of ' | t)) + name()"
      >
        <ui-icon [name]="stopped() ? 'start' : 'pause'" />
      </button>
    </div>
    <a class="watch" [routerLink]="['/videos', slug()]">
      <ui-icon name="play" /><span class="say">{{ 'Watch it move' | t }}</span
      ><span class="unseen">{{ ', video of {seconds} seconds' | t: { seconds: clip().seconds } }}</span>
    </a>
  `,
  styleUrl: './moving.css',
})
export class Moving {
  readonly clip = input.required<Clip>();
  /** The product's own part of the address. */
  readonly slug = input.required<string>();
  readonly name = input.required<string>();

  protected readonly server = isPlatformServer(inject(PLATFORM_ID));
  private readonly frame = viewChild.required<ElementRef<HTMLElement>>('frame');

  /** The video under a name of its own, so that another product starts with its own video. */
  protected readonly clips = computed(() => [this.clip()]);
  private readonly share = signal(0);
  /** Stopped by the person, or never started because they asked for calm. */
  protected readonly stopped = linkedSignal({ source: this.clip, computation: () => !this.server && !mayStart() });
  protected readonly mode = computed<Mode>(() => (this.share() >= SEEN && !this.stopped() ? 'on' : 'still'));

  constructor() {
    const destroyed = inject(DestroyRef);
    afterNextRender(() => {
      const watch = new IntersectionObserver(
        (all) => {
          const { isIntersecting, intersectionRatio } = all[all.length - 1];
          this.share.set(isIntersecting ? intersectionRatio : 0);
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
