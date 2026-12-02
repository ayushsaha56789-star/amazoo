import { afterNextRender, inject, Injector, signal } from '@angular/core';

import { why } from '../core/server';

/**
 * What a list of photos or videos keeps while one of its items is changed, moved or removed: which one, whether the
 * server is busy, and what went wrong with which item. Make it as a field of a component.
 */
export class Shelf {
  /** The item whose form is open, or 0. */
  readonly changing = signal(0);
  /** The item that asks "Remove it?", or 0. */
  readonly removing = signal(0);
  readonly busy = signal(false);
  readonly problem = signal<{ id: number; text: string } | null>(null);
  private readonly injector = inject(Injector);

  /** One change of an item. When it works, the focus goes to the first of "then" that can take it. */
  async run(id: number, work: () => Promise<unknown>, ...then: string[]): Promise<boolean> {
    if (this.busy()) return false;
    this.busy.set(true);
    this.problem.set(null);
    try {
      await work();
      this.changing.set(0);
      this.removing.set(0);
      this.focus(...then);
      return true;
    } catch (e) {
      this.problem.set({ id, text: why(e) });
      return false;
    } finally {
      this.busy.set(false);
    }
  }

  open(id: number, kind: 'changing' | 'removing'): void {
    this.problem.set(null);
    this.changing.set(kind === 'changing' ? id : 0);
    this.removing.set(kind === 'removing' ? id : 0);
  }

  /** Closes the open form or question and gives the focus back to the button that opened it. */
  close(back: string): void {
    this.changing.set(0);
    this.removing.set(0);
    this.focus(back);
  }

  /** After the page is drawn again: the first of these that can take the focus. */
  focus(...ids: string[]): void {
    afterNextRender(
      {
        write: () => {
          for (const id of ids) {
            const target = document.getElementById(id) as HTMLButtonElement | null;
            if (target && !target.disabled) {
              target.focus();
              return;
            }
          }
        },
      },
      { injector: this.injector },
    );
  }
}

/** The ids of a list with one of them moved a place up (-1) or down (1). */
export function reordered(ids: readonly number[], id: number, by: -1 | 1): number[] {
  const next = [...ids];
  const i = next.indexOf(id);
  const j = i + by;
  if (i >= 0 && j >= 0 && j < next.length) [next[i], next[j]] = [next[j], next[i]];
  return next;
}

/** The file chosen in a form, if any. */
export function chosen(data: FormData): File | null {
  const file = data.get('file');
  return file instanceof File && file.size > 0 ? file : null;
}

/** "12 seconds". */
export const seconds = (n: number): string => {
  const whole = Math.round(n);
  return `${whole} ${whole === 1 ? 'second' : 'seconds'}`;
};
