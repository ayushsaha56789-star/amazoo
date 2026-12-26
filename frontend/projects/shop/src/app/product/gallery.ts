import { Component, computed, ElementRef, input, linkedSignal, viewChild } from '@angular/core';
import { calm, type Colour, Icon, type Model, Photo } from 'ui';

import { Tilt } from '../wall/tilt';
import { T } from '../words/t';
import { ModelView } from './model-view';

/**
 * The photos of one colour, side by side: a swipe, the arrow keys or a press on a small photo shows the next one.
 * Another colour covers the old photos and starts again at its first one. A product with a 3D model can be turned
 * round in place of its photos (model-view.ts), in the colour that is chosen.
 */
@Component({
  selector: 'shop-gallery',
  imports: [Icon, ModelView, Photo, T, Tilt],
  template: `
    @let m = model();
    <div class="stage" shopTilt [class.three]="three()">
      <div class="field" [style.background-color]="colour().pictures[0]?.tone">
        @for (c of shown(); track c.key) {
          @let many = c.pictures.length > 1;
          <div
            #strip
            class="strip"
            [attr.role]="many ? 'region' : null"
            [attr.aria-label]="many ? ('Photos' | t) : null"
            [attr.tabindex]="many ? 0 : null"
            [inert]="three()"
            [animate.enter]="turned() ? ['wipe'] : []"
            animate.leave="stay"
            (scroll)="seen($event)"
          >
            @for (photo of c.pictures; track photo.id; let i = $index) {
              <ui-photo [picture]="photo" [first]="i === 0" sizes="(max-width: 640px) 94vw, 50vw" />
            }
          </div>
        }
        @if (m && three()) {
          <shop-model-view [model]="m" [colour]="colour().name" [style.--tone]="colour().pictures[0]?.tone" />
        }
      </div>
      @if (m) {
        <button type="button" class="turn" (click)="three.set(!three())">
          @if (three()) {
            <ui-icon name="back" /><span class="say">{{ 'Back to the photos' | t }}</span>
          } @else {
            <ui-icon name="turn" /><span>{{ 'Turn it in 3D' | t }}</span>&ngsp;<span class="mb">{{ size() }}</span>
          }
        </button>
      }
    </div>
    @if (m && three()) {
      <p class="hint">
        <span class="fine">{{ 'Drag to turn it. Ctrl and the wheel bring it closer.' | t }}</span>
        <span class="coarse">{{ 'Drag sideways to turn it. Pinch to bring it closer.' | t }}</span>
        @if (m.colours.length && !m.colours.includes(colour().name)) {
          {{ 'The 3D model does not come in {name}.' | t: { name: colour().name } }}
        }
      </p>
    }
    @if (colour().pictures.length > 1 || m) {
      <div class="thumbs" role="group" [attr.aria-label]="'Choose a photo' | t">
        @for (photo of colour().pictures; track photo.id; let i = $index; let n = $count) {
          <button
            type="button"
            [attr.aria-label]="'Photo {n} of {count}' | t: { n: i + 1, count: n }"
            [attr.aria-current]="i === at() && !three() ? 'true' : null"
            (click)="show(i)"
          >
            <ui-photo [picture]="photo" [quiet]="true" sizes="48px" />
          </button>
        }
        @if (m) {
          <button
            type="button"
            class="d3"
            [attr.aria-label]="'See it in 3D' | t"
            [attr.aria-current]="three() ? 'true' : null"
            (click)="three.set(true)"
          >
            <ui-icon name="turn" /><span>3D</span>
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
  /** The product in 3D, if it has a model. */
  readonly model = input<Model>();

  /** The photos, under a name that changes with the colour and with the product: then they start again. */
  protected readonly shown = computed(() => {
    const c = this.colour();
    return [{ key: c.pictures[0]?.id ?? c.name, pictures: c.pictures }];
  });
  /** The photo in front. */
  protected readonly at = linkedSignal({ source: () => this.shown()[0].key, computation: () => 0 });
  private readonly strip = viewChild<ElementRef<HTMLElement>>('strip');
  /** The model is shown in place of the photos. Another product starts with its photos again. */
  protected readonly three = linkedSignal({ source: () => this.model()?.id, computation: () => false });
  /** How much the model weighs, for whoever pays for their data: "1.4 MB". */
  protected readonly size = computed(() => `${((this.model()?.bytes ?? 0) / 1_000_000).toFixed(1)} MB`);

  protected seen(event: Event): void {
    const strip = event.target as HTMLElement;
    if (strip.clientWidth) this.at.set(Math.round(strip.scrollLeft / strip.clientWidth));
  }

  protected show(at: number): void {
    this.three.set(false);
    const strip = this.strip()?.nativeElement;
    strip?.scrollTo({ left: at * strip.clientWidth, behavior: calm() ? 'instant' : 'smooth' });
  }
}
