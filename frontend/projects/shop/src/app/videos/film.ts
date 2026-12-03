import { isPlatformServer } from '@angular/common';
import {
  afterRenderEffect,
  Component,
  computed,
  ElementRef,
  inject,
  input,
  output,
  PLATFORM_ID,
  untracked,
  viewChild,
} from '@angular/core';
import { calm, type Clip, Photo } from 'ui';

/** Off has nothing loaded, so only its first picture is seen. Still has stopped where it was. */
export type Mode = 'off' | 'still' | 'on';

const line = () => (navigator as { connection?: { saveData?: boolean; effectiveType?: string } }).connection;

/** A video starts by itself only if the person did not ask their device for calm, or to save data. */
export const mayStart = () => !calm() && !line()?.saveData;

/** A product as it moves, without sound. Nothing is loaded before it plays, and its first picture is already there. */
@Component({
  selector: 'shop-film',
  imports: [Photo],
  template: `
    @let c = clip();
    <ui-photo [picture]="c.poster" [sizes]="sizes()" [first]="first()" [quiet]="true" />
    @if (!quiet() || mode() !== 'off') {
      <video
        #film
        muted
        loop
        playsinline
        preload="none"
        [attr.controls]="plain() ? '' : null"
        [attr.src]="plain()"
        [attr.aria-label]="quiet() ? null : c.caption"
        [attr.aria-hidden]="quiet() || null"
        (timeupdate)="progress.emit(film.currentTime / (film.duration || 1))"
      ></video>
    }
  `,
  styles: `
    :host {
      position: relative;
      display: block;
      width: 100%;
      height: 100%;
      overflow: hidden;
    }
    ui-photo,
    video {
      position: absolute;
      inset: 0;
      width: 100%;
      height: 100%;
      border-radius: 0;
      aspect-ratio: auto;
      object-fit: cover;
    }
    :host::after {
      content: '';
      position: absolute;
      inset: 0;
      background: var(--dim);
      pointer-events: none;
    }
    ui-photo::after {
      content: none;
    }
  `,
})
export class Film {
  readonly clip = input.required<Clip>();
  readonly mode = input.required<Mode>();
  readonly sizes = input('100vw');
  readonly first = input(false);
  /** Only to look at, where the words next to it already say what it is. */
  readonly quiet = input(false);
  /** From 0 at the start to 1 at the end. */
  readonly progress = output<number>();
  /** The browser does not let it play. */
  readonly refused = output<void>();

  private readonly server = isPlatformServer(inject(PLATFORM_ID));
  private readonly film = viewChild<ElementRef<HTMLVideoElement>>('film');

  /** Before any script has loaded, the browser plays the video with its own buttons. */
  protected readonly plain = computed(() =>
    this.server && !this.quiet() ? this.path(Math.max(...this.clip().widths)) : null,
  );

  constructor() {
    afterRenderEffect(() => {
      const film = this.film()?.nativeElement;
      const mode = this.mode();
      const clip = this.clip();
      if (!film) return;
      untracked(() => {
        if (mode === 'on') this.play(film, clip);
        else film.pause();
        if (mode === 'off' && film.hasAttribute('src')) {
          film.removeAttribute('src');
          film.load();
          this.progress.emit(0);
        }
      });
    });
  }

  private play(film: HTMLVideoElement, clip: Clip): void {
    if (!film.hasAttribute('src')) film.src = this.path(width(film, clip.widths));
    film.muted = true;
    film.play().catch((e: DOMException) => {
      // another page or another video was faster
      if (e.name !== 'AbortError') this.refused.emit();
    });
  }

  private path(width: number): string {
    return `/media/${this.clip().id}/${width}.mp4`;
  }
}

/** The smallest one that looks sharp here. A slow line gets the smallest of all. */
function width(film: HTMLVideoElement, widths: number[]): number {
  const slow = line()?.saveData || /[23]g/.test(line()?.effectiveType ?? '');
  const needed = slow ? 0 : film.clientWidth * Math.min(devicePixelRatio, 2) * 0.85;
  return widths.find((w) => w >= needed) ?? Math.max(...widths);
}
