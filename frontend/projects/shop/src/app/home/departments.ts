import { afterNextRender, Component, computed, DestroyRef, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Photo, type Picture } from 'ui';

import { Shop } from '../core/shop';
import { NOTHING } from '../search/asked';
import { T } from '../words/t';

/**
 * The departments of the front page as tiles, each with a photo of something in it. The names come with the page; the
 * photos come once the page is quiet, from the first page of each department, which is the very answer the department
 * asks for when it opens, so a tap on a tile opens it at once. Until then, and without JavaScript, a tile is its name
 * on a soft square.
 */
@Component({
  selector: 'shop-departments',
  imports: [RouterLink, Photo, T],
  template: `
    <nav [attr.aria-label]="'Departments' | t">
      <ul>
        @for (d of departments(); track d.slug) {
          <li>
            <a [routerLink]="['/c', d.slug]">
              <span class="pic">
                @if (photos()[d.slug]; as p) {
                  <ui-photo [picture]="p" [quiet]="true" sizes="(max-width: 640px) 96px, 200px" />
                }
              </span>
              <span class="name">{{ d.name }}</span>
            </a>
          </li>
        }
      </ul>
    </nav>
  `,
  styles: `
    :host {
      display: block;
    }
    /* a row that fills the width on a wide screen, and slides when the tiles do not fit */
    ul {
      display: flex;
      gap: 16px;
      overflow-x: auto;
      scrollbar-width: none;
      margin: 0 calc(-1 * var(--pr)) 0 calc(-1 * var(--pl));
      padding: 4px var(--pr) 4px var(--pl);
    }
    li {
      flex: 1 1 0;
      min-width: 112px;
      max-width: 200px;
    }
    a {
      display: grid;
      gap: 10px;
      justify-items: center;
      color: var(--ink);
      text-decoration: none;
      border-radius: var(--radius-l);
    }
    a:focus-visible {
      outline: 2px solid var(--acc);
      outline-offset: 2px;
    }
    .pic {
      display: block;
      width: 100%;
      aspect-ratio: 1;
      overflow: hidden;
      border-radius: var(--radius-l);
      background: var(--s3);
      border: 1px solid var(--line);
      transition: border-color var(--t-move) var(--ease);
    }
    ui-photo {
      height: 100%;
      border-radius: 0;
      animation: appear var(--t-page) ease-out both;
    }
    .name {
      min-height: 24px;
      max-width: 100%;
      padding-inline: 4px;
      font-size: 15px;
      line-height: 24px;
      font-weight: 500;
      text-align: center;
      overflow-wrap: anywhere;
      transition: color var(--t-move) var(--ease);
    }
    a:active .pic {
      scale: 0.98;
    }
    /* without JavaScript the photos never come: the names stand alone, as a row of quiet buttons */
    @media (scripting: none) {
      .pic {
        display: none;
      }
      a {
        min-height: var(--tap);
        place-content: center;
        border: 1px solid var(--line);
        background: var(--s2);
      }
    }
    @media (hover: hover) {
      a:hover .pic {
        border-color: var(--bold);
      }
      a:hover ui-photo {
        --zoom: 1.04;
      }
      a:hover .name {
        color: var(--acc);
      }
    }
    @media (max-width: 640px) {
      ul {
        gap: 12px;
      }
      li {
        flex: 0 0 96px;
        min-width: 0;
      }
      a {
        gap: 8px;
      }
      .name {
        font-size: 14px;
        line-height: 20px;
      }
    }
  `,
})
export class Departments {
  private readonly shop = inject(Shop);

  protected readonly departments = computed(() => this.shop.info()?.departments ?? []);
  /** A photo for each department that has something to show, by its slug. */
  protected readonly photos = signal<Record<string, Picture>>({});

  constructor() {
    const destroyed = inject(DestroyRef);
    afterNextRender(() => {
      const load = () => !destroyed.destroyed && this.load();
      const idle = window.requestIdleCallback?.(load, { timeout: 2000 });
      const timer = idle === undefined ? setTimeout(load, 300) : undefined;
      destroyed.onDestroy(() => (idle === undefined ? clearTimeout(timer) : cancelIdleCallback(idle)));
    });
  }

  private async load(): Promise<void> {
    const found = await Promise.allSettled(
      this.departments().map(async (d) => {
        const { cards } = await this.shop.wall(NOTHING, d.slug);
        const shown = cards.find((c) => c.picture && !c.soldOut) ?? cards.find((c) => c.picture);
        return [d.slug, shown?.picture] as const;
      }),
    );
    const photos: Record<string, Picture> = {};
    for (const f of found) if (f.status === 'fulfilled' && f.value[1]) photos[f.value[0]] = f.value[1];
    this.photos.set(photos);
  }
}
