import { Component, inject, input, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { Reel } from 'ui';

import { Pages } from '../core/pages';
import { Film, mayStart } from '../videos/film';
import { T } from '../words/t';

/** A row of products as they move. Each one plays while the mouse or the keyboard is on it. */
@Component({
  selector: 'shop-strip',
  imports: [RouterLink, Film, T],
  template: `
    <section class="in" aria-labelledby="move">
      <div class="top">
        <h2 class="h" id="move">{{ 'See it move before you buy' | t }}</h2>
        <a class="lk" routerLink="/videos">{{ 'All videos' | t }}</a>
      </div>
      <ul>
        @for (r of reels(); track r.card.slug) {
          @let slug = r.card.slug;
          <li>
            <a
              #link
              [routerLink]="['/videos', slug]"
              [style.view-transition-name]="pages.film() === slug ? 'photo' : null"
              (click)="pages.film.set(slug)"
              (pointerenter)="$event.pointerType === 'mouse' && start(slug)"
              (pointerleave)="on.set('')"
              (focus)="link.matches(':focus-visible') && start(slug)"
              (blur)="on.set('')"
            >
              <shop-film
                [clip]="r.clip"
                [mode]="on() === slug ? 'on' : 'off'"
                [quiet]="true"
                sizes="(max-width: 640px) 31vw, 190px"
              />
              <span class="name">{{ r.card.name }}<span class="unseen">{{ ', video of {seconds} seconds' | t: { seconds: r.clip.seconds } }}</span></span>
            </a>
          </li>
        }
      </ul>
    </section>
  `,
  styles: `
    :host {
      display: block;
      padding-block: 40px 8px;
    }
    .top {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 16px;
      margin-bottom: 16px;
    }
    .lk {
      flex: none;
    }
    ul {
      display: grid;
      grid-template-columns: repeat(6, minmax(0, 1fr));
      gap: 12px;
    }
    /* each film on a grey tile with a thin line; its name on a dark band at the foot */
    li a {
      position: relative;
      display: block;
      aspect-ratio: 9 / 15;
      overflow: hidden;
      border-radius: var(--radius-l);
      background: var(--s3);
      border: 1px solid var(--line);
      transition:
        translate var(--t-move) var(--ease),
        box-shadow var(--t-move) var(--ease);
    }
    shop-film {
      height: 100%;
      border-radius: 0;
    }
    li a:active {
      scale: 0.98;
    }
    .name {
      position: absolute;
      inset: auto 8px 8px;
      border-radius: 8px;
      background: rgb(23 16 43 / 0.78);
      color: #fff;
      padding: 6px 8px;
      font-size: 13px;
      line-height: 18px;
      font-weight: 500;
      overflow-wrap: anywhere;
    }
    @media (hover: hover) {
      li a:hover {
        translate: 0 -2px;
        box-shadow: var(--hard-l);
      }
    }
    @media (max-width: 640px) {
      ul {
        grid-template-columns: repeat(3, minmax(0, 1fr));
        gap: 8px;
      }
      li a {
        border-radius: 12px;
      }
      .name {
        inset: auto 4px 4px;
        border-radius: 6px;
        padding: 4px 6px;
        font-size: 12px;
        line-height: 16px;
      }
    }
  `,
})
export class Strip {
  readonly reels = input.required<Reel[]>();

  protected readonly pages = inject(Pages);
  protected readonly on = signal('');

  protected start(slug: string): void {
    if (mayStart()) this.on.set(slug);
  }
}
