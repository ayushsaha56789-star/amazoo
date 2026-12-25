import { isPlatformBrowser } from '@angular/common';
import { DestroyRef, Directive, ElementRef, inject, PLATFORM_ID } from '@angular/core';

/**
 * Makes a thing lean towards the mouse, as if it stood on the table: the side under the pointer comes closer. It
 * writes where the pointer is as --rx and --ry (from -1 to 1, 0 in the middle) and --mx and --my (in % of the thing),
 * and the class "tilt" while it leans; the styles of the thing turn these into a slant and a shine. Only a mouse or a
 * pen leans it, never a finger, which scrolls, and nothing leans for who asked their device for less movement.
 */
@Directive({
  selector: '[shopTilt]',
  host: {
    '(pointermove)': 'move($event)',
    '(pointerleave)': 'rest()',
  },
})
export class Tilt {
  private readonly box = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly still =
    isPlatformBrowser(inject(PLATFORM_ID)) && typeof matchMedia === 'function'
      ? matchMedia('(prefers-reduced-motion: reduce)')
      : null;
  private frame = 0;

  constructor() {
    inject(DestroyRef).onDestroy(() => cancelAnimationFrame(this.frame));
  }

  protected move(event: PointerEvent): void {
    if (event.pointerType === 'touch' || !this.still || this.still.matches) return;
    const { clientX, clientY } = event;
    cancelAnimationFrame(this.frame);
    this.frame = requestAnimationFrame(() => {
      // the size without the slant, so that leaning does not move where the middle is
      const r = this.box.getBoundingClientRect();
      const width = this.box.offsetWidth || r.width;
      const height = this.box.offsetHeight || r.height;
      const x = Math.min(1, Math.max(0, (clientX - (r.left + r.width / 2)) / width + 0.5));
      const y = Math.min(1, Math.max(0, (clientY - (r.top + r.height / 2)) / height + 0.5));
      const style = this.box.style;
      style.setProperty('--ry', ((x - 0.5) * 2).toFixed(3));
      style.setProperty('--rx', ((0.5 - y) * 2).toFixed(3));
      style.setProperty('--mx', `${(x * 100).toFixed(1)}%`);
      style.setProperty('--my', `${(y * 100).toFixed(1)}%`);
      this.box.classList.add('tilt');
    });
  }

  protected rest(): void {
    cancelAnimationFrame(this.frame);
    const style = this.box.style;
    for (const name of ['--rx', '--ry', '--mx', '--my']) style.removeProperty(name);
    this.box.classList.remove('tilt');
  }
}
