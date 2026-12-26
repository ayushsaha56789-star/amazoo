import {
  afterNextRender,
  Component,
  computed,
  CUSTOM_ELEMENTS_SCHEMA,
  DestroyRef,
  ElementRef,
  inject,
  input,
  signal,
} from '@angular/core';
import { calm, Icon, type Model } from 'ui';

import { T, Tx } from '../words/t';

/** The code that draws in 3D, fetched once: the first time somebody asks to see a thing in 3D, and never before. */
let viewer: Promise<unknown> | undefined;

function load(): Promise<unknown> {
  viewer ??= import('@google/model-viewer').catch((error: unknown) => {
    viewer = undefined; // a lost connection may be back the next time
    throw error;
  });
  return viewer;
}

/** Whether this device can draw in 3D at all: some old phones, and browsers that turned it off, cannot. */
function canDraw(): boolean {
  try {
    const gl = document.createElement('canvas').getContext('webgl2');
    gl?.getExtension('WEBGL_lose_context')?.loseContext();
    return gl !== null;
  } catch {
    return false;
  }
}

type State = 'loading' | 'shown' | 'broken' | 'cannot';

/**
 * The product in 3D, over its photos: a drag turns it, a pinch or Ctrl and the wheel brings it closer, and the arrow
 * keys turn it too. It shows the colour that is chosen, when the model has it. On a phone that can, "View in your room"
 * puts it where the camera looks, as large as it really is. Only the browser ever draws it; until it is ready the
 * photo stays in sight, with a bar that fills.
 */
@Component({
  selector: 'shop-model-view',
  imports: [Icon, T, Tx],
  schemas: [CUSTOM_ELEMENTS_SCHEMA],
  template: `
    @switch (state()) {
      @case ('cannot') {
        <p class="say" role="status">{{ 'This device cannot show things in 3D. The photos show it from every side.' | t }}</p>
      }
      @case ('broken') {
        <p class="say" role="status">{{ 'The 3D model cannot be shown just now. Please try again later.' | t }}</p>
      }
      @default {
        <!-- the camera stands a little further back than the closest it could, and looks a little below the middle:
             the thing rises clear of the button that leads back to the photos, its foot and its shadow in sight -->
        <model-viewer
          [class.on]="state() === 'shown'"
          [attr.src]="src()"
          [attr.alt]="model().alt | tx"
          [attr.variant-name]="variant()"
          [attr.auto-rotate]="still ? null : ''"
          camera-controls
          touch-action="pan-y"
          interaction-prompt="none"
          camera-orbit="-28deg 74deg 122%"
          camera-target="auto 78% auto"
          auto-rotate-delay="2500"
          rotation-per-second="16deg"
          shadow-intensity="1"
          shadow-softness="0.9"
          environment-image="neutral"
          ar
          ar-modes="webxr scene-viewer quick-look"
          ar-scale="fixed"
          (progress)="loading($event)"
          (load)="state.set('shown')"
          (error)="state.set('broken')"
        >
          <span slot="progress-bar"></span>
          <button slot="ar-button" type="button" class="ar"><ui-icon name="room" />{{ 'View in your room' | t }}</button>
        </model-viewer>
        @if (state() === 'loading') {
          <div
            class="bar"
            role="progressbar"
            aria-valuemin="0"
            aria-valuemax="100"
            [attr.aria-valuenow]="share()"
            [attr.aria-label]="'Loading the 3D model' | t"
          >
            <i [style.width.%]="share()"></i>
          </div>
        }
      }
    }
  `,
  styleUrl: './model-view.css',
})
export class ModelView {
  readonly model = input.required<Model>();
  /** The colour that is chosen on the page. */
  readonly colour = input('');

  /** Asked for calm: then the model stands still until it is turned. */
  protected readonly still = calm();
  protected readonly state = signal<State>('loading');
  /** How much of the model has come, from 0 to 100. */
  protected readonly share = signal(0);

  protected readonly src = computed(() => `/media/${this.model().id}/model.glb`);
  /** The chosen colour, when the model can show it; else the model's own. */
  protected readonly variant = computed(() =>
    this.model().colours.includes(this.colour()) ? this.colour() : null,
  );

  constructor() {
    const host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
    // the wheel scrolls the page, as everywhere: only with Ctrl (or a pinch on a touchpad, which sends Ctrl) does it
    // bring the model closer, so that nobody is caught on the way down the page
    const wheel = (event: WheelEvent) => {
      if (!event.ctrlKey && !event.metaKey) event.stopPropagation();
    };
    host.addEventListener('wheel', wheel, { capture: true, passive: true });
    inject(DestroyRef).onDestroy(() => host.removeEventListener('wheel', wheel, { capture: true }));

    afterNextRender(() => {
      if (!canDraw()) {
        this.state.set('cannot');
        return;
      }
      load().catch(() => this.state.set('broken'));
    });
  }

  protected loading(event: Event): void {
    const done = (event as CustomEvent<{ totalProgress?: number }>).detail?.totalProgress ?? 0;
    this.share.set(Math.round(Math.min(1, Math.max(0, done)) * 100));
  }
}
