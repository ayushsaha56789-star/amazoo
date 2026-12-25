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
      padding-block: 32px 8px;
    }
    .top {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 16px;
      margin-bottom: 14px;
    }
    .lk {
      flex: none;
    }
    ul {
      display: grid;
      grid-template-columns: repeat(6, minmax(0, 1fr));
      gap: 14px;
    }
    /* each film in a frame of one of the bright colours with an ink edge, like a sticker of a story */
    li a {
      position: relative;
      display: block;
      aspect-ratio: 9 / 15;
      padding: 4px;
      border-radius: 24px;
      background: #5b2eff;
      border: 2px solid var(--edge);
      box-shadow: var(--hard);
      transition:
        transform var(--t-move) var(--ease),
        box-shadow var(--t-move) var(--ease);
    }
    li:nth-child(3n + 2) a {
      background: #ff4d9d;
    }
    li:nth-child(3n) a {
      background: #c8f526;
    }
    shop-film {
      border-radius: 18px;
      border: 2px solid #17102b;
    }
    li:nth-child(odd) a {
      --turn: -2deg;
    }
    li:nth-child(even) a {
      --turn: 2deg;
    }
    li a:active {
      transform: scale(0.97);
    }
    /* the name on a dark pill of glass at the foot of the film */
    .name {
      position: absolute;
      inset: auto 11px 11px;
      border-radius: 12px;
      background: #17102b;
      color: #fff;
      padding: 8px 10px;
      font-size: 14px;
      line-height: 18px;
      font-weight: 650;
      overflow-wrap: anywhere;
    }
    @media (hover: hover) {
      li a:hover {
        transform: translateY(-6px) rotate(var(--turn)) scale(1.03);
        box-shadow: var(--hard-l);
      }
    }
    @media (max-width: 640px) {
      ul {
        grid-template-columns: repeat(3, minmax(0, 1fr));
        gap: 8px;
      }
      li a {
        border-radius: 18px;
        padding: 3px;
        box-shadow: var(--hard-s);
      }
      shop-film {
        border-radius: 13px;
      }
      .name {
        inset: auto 6px 6px;
        border-radius: 10px;
        padding: 6px 8px;
        font-size: 13px;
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
