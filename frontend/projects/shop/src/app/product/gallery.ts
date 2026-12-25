import { Component, computed, ElementRef, input, linkedSignal, viewChild } from '@angular/core';
import { calm, type Colour, Photo } from 'ui';

import { Tilt } from '../wall/tilt';
import { T } from '../words/t';

/**
 * The photos of one colour, side by side: a swipe, the arrow keys or a press on a small photo shows the next one.
 * Another colour covers the old photos and starts again at its first one.
 */
@Component({
  selector: 'shop-gallery',
  imports: [Photo, T, Tilt],
  template: `
    <div class="stage" shopTilt>
      <div class="field" [style.background-color]="colour().pictures[0]?.tone">
        @for (c of shown(); track c.key) {
          @let many = c.pictures.length > 1;
          <div
            #strip
            class="strip"
            [attr.role]="many ? 'region' : null"
            [attr.aria-label]="many ? ('Photos' | t) : null"
            [attr.tabindex]="many ? 0 : null"
            [animate.enter]="turned() ? ['wipe'] : []"
            animate.leave="stay"
            (scroll)="seen($event)"
          >
            @for (photo of c.pictures; track photo.id; let i = $index) {
              <ui-photo [picture]="photo" [first]="i === 0" sizes="(max-width: 640px) 94vw, 50vw" />
            }
          </div>
        }
      </div>
    </div>
    @if (colour().pictures.length > 1) {
      <div class="thumbs" role="group" [attr.aria-label]="'Choose a photo' | t">
        @for (photo of colour().pictures; track photo.id; let i = $index; let n = $count) {
          <button
            type="button"
            [attr.aria-label]="'Photo {n} of {count}' | t: { n: i + 1, count: n }"
            [attr.aria-current]="i === at() ? 'true' : null"
            (click)="show(i)"
          >
            <ui-photo [picture]="photo" [quiet]="true" sizes="48px" />
          </button>
        }
      </div>
    }
  `,
  styleUrl: './gallery.css',
})
export class Gallery {
  readonly colour = input.required<Colour>();
  /** True when the colour was changed here: then its photos wipe in. */
  readonly turned = input(false);

  /** The photos, under a name that changes with the colour and with the product: then they start again. */
  protected readonly shown = computed(() => {
    const c = this.colour();
    return [{ key: c.pictures[0]?.id ?? c.name, pictures: c.pictures }];
  });
  /** The photo in front. */
  protected readonly at = linkedSignal({ source: () => this.shown()[0].key, computation: () => 0 });
  private readonly strip = viewChild<ElementRef<HTMLElement>>('strip');

  protected seen(event: Event): void {
    const strip = event.target as HTMLElement;
    if (strip.clientWidth) this.at.set(Math.round(strip.scrollLeft / strip.clientWidth));
  }

  protected show(at: number): void {
    const strip = this.strip()?.nativeElement;
    strip?.scrollTo({ left: at * strip.clientWidth, behavior: calm() ? 'instant' : 'smooth' });
  }
}
