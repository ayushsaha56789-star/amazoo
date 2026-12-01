import { afterRenderEffect, type AnimationCallbackEvent, Component, effect, ElementRef, inject, input } from '@angular/core';
import { calm, type Card as CardView, timing } from 'ui';

import { Card } from './card';

/** The goods. When they change, the ones that stay move to their new places. */
@Component({
  selector: 'shop-wall',
  imports: [Card],
  template: `
    @for (c of cards(); track c.slug; let i = $index) {
      <shop-card
        [card]="c"
        [chosen]="chosen()"
        [class.big]="lead() && i === 0"
        [class.wide]="lead() && i === 6"
        [first]="i < 6"
        [sizes]="lead() && i === 0 ? big : small"
        [attr.data-slug]="c.slug"
        (animate.leave)="leave($event)"
      />
    }
  `,
  styles: `
    :host {
      display: grid;
      grid-template-columns: repeat(5, minmax(0, 1fr));
      grid-auto-flow: dense;
      gap: 24px 16px;
      padding-bottom: 40px;
      position: relative;
    }
    .big {
      grid-column: span 2;
      grid-row: span 2;
    }
    /* the photo fills what the neighbours give it, but never less than its own shape */
    @media (min-width: 641px) {
      .big ::ng-deep .pic {
        flex: 1;
      }
      .big ::ng-deep .pic::before {
        content: '';
        display: block;
        padding-top: 100%;
      }
      .big ::ng-deep ui-photo {
        position: absolute;
        inset: 0;
        aspect-ratio: auto;
      }
    }
    @media (max-width: 1000px) {
      :host {
        grid-template-columns: repeat(4, minmax(0, 1fr));
      }
    }
    @media (min-width: 821px) and (max-width: 1000px) {
      .wide {
        grid-column: span 2;
      }
      .wide ::ng-deep .pic {
        flex: 1;
      }
      .wide ::ng-deep .pic::before {
        content: '';
        display: block;
        padding-top: 45%;
      }
      .wide ::ng-deep ui-photo {
        position: absolute;
        inset: 0;
        aspect-ratio: auto;
      }
    }
    @media (max-width: 820px) {
      :host {
        grid-template-columns: repeat(3, minmax(0, 1fr));
        gap: 20px 14px;
      }
    }
    @media (max-width: 640px) {
      :host {
        grid-template-columns: repeat(2, minmax(0, 1fr));
        gap: 20px 12px;
      }
      .big {
        grid-row: auto;
      }
      .big ::ng-deep ui-photo {
        aspect-ratio: 1 / 0.74;
      }
      .wide {
        grid-column: span 2;
      }
      .wide ::ng-deep ui-photo {
        aspect-ratio: 1 / 0.6;
      }
    }
  `,
})
export class Wall {
  readonly cards = input.required<CardView[]>();
  /** The first card is large. For the front page. */
  readonly lead = input(false);
  /** The product opens in the colour and the size that were looked for. */
  readonly chosen = input<{ size?: string } | null>(null);

  protected readonly small = '(max-width: 640px) 46vw, (max-width: 820px) 31vw, (max-width: 1000px) 23vw, 235px';
  protected readonly big = '(max-width: 640px) 94vw, (max-width: 820px) 63vw, (max-width: 1000px) 47vw, 490px';

  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private before: { at: DOMRect; cards: Map<string, DOMRect> } | null = null;

  constructor() {
    // runs before the goods change on the page
    effect(() => {
      this.cards();
      this.measure();
    });
    afterRenderEffect({
      read: () => {
        this.cards();
        this.move();
      },
    });
  }

  private items(): HTMLElement[] {
    return [...(this.host.children ?? [])] as HTMLElement[];
  }

  private measure(): void {
    if (typeof this.host.getBoundingClientRect !== 'function') return;
    const items = this.items();
    this.before = items.length
      ? {
          at: this.host.getBoundingClientRect(),
          cards: new Map(items.map((e) => [e.dataset['slug'] ?? '', e.getBoundingClientRect()])),
        }
      : null;
  }

  private move(): void {
    const before = this.before;
    this.before = null;
    if (!before || calm()) return;
    const at = this.host.getBoundingClientRect();
    for (const e of this.items()) {
      const old = before.cards.get(e.dataset['slug'] ?? '');
      const now = e.getBoundingClientRect();
      if (old) {
        // measured from the wall, so a scroll in between does not count
        const x = old.left - before.at.left - (now.left - at.left);
        const y = old.top - before.at.top - (now.top - at.top);
        if (Math.abs(x) + Math.abs(y) > 1)
          e.animate([{ transform: `translate(${x}px, ${y}px)` }, { transform: 'none' }], timing('--t-move'));
      } else {
        e.animate([{ opacity: 0, transform: 'scale(.96)' }, { opacity: 1, transform: 'none' }], timing('--t-message'));
      }
    }
  }

  protected leave({ target, animationComplete }: AnimationCallbackEvent): void {
    const e = target as HTMLElement;
    const old = this.before?.cards.get(e.dataset['slug'] ?? '');
    if (!old || !this.before || calm()) return animationComplete();
    const { at } = this.before;
    e.inert = true;
    e.style.cssText += `;position:absolute;pointer-events:none;left:${old.left - at.left}px;top:${old.top - at.top}px;width:${old.width}px`;
    e.animate([{ opacity: 1 }, { opacity: 0, transform: 'scale(.96)' }], {
      ...timing('--t-fade'),
      fill: 'forwards',
    }).finished.finally(animationComplete);
  }
}
