import {
  afterNextRender,
  Component,
  computed,
  type ElementRef,
  inject,
  Injector,
  input,
  linkedSignal,
  resource,
  signal,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { Icon, Photo, type Picture, type ReviewsPage, Stars } from 'ui';

import { Reviews } from '../core/reviews';
import { Shop } from '../core/shop';
import { placedOn } from '../orders/when';
import { T } from '../words/t';

/**
 * The reviews of a product on its page, from people who bought it here: how many and their stars, then the reviews
 * themselves, newest first, with their photos and the shop's answers. A bar of stars shows only those reviews.
 */
@Component({
  selector: 'shop-reviews',
  imports: [RouterLink, Icon, Photo, Stars, T],
  template: `
    <section class="reviews" aria-labelledby="reviews-heading">
      <div class="top">
        <h2 #heading class="d" id="reviews-heading" tabindex="-1">{{ 'Reviews from buyers' | t }}</h2>
        <a class="btn s" [routerLink]="['/review', slug()]">{{ 'Write a review' | t }}</a>
      </div>
      @if (shown(); as r) {
        @if (!r.summary.reviews) {
          <p class="m">{{ 'No reviews yet. Bought it here? Tell others what you think of it.' | t }}</p>
        } @else {
          <div class="sum panel">
            <p class="avg">
              <b class="big">{{ average() }}</b>
              <span>
                <ui-stars [stars]="r.summary.average" />
                <span class="m">{{ r.summary.reviews === 1 ? ('1 review' | t) : ('{n} reviews' | t: { n: r.summary.reviews }) }}</span>
              </span>
            </p>
            <ul class="bars" [attr.aria-label]="'Show only the reviews with' | t">
              @for (c of r.summary.counts; track c.stars) {
                <li>
                  <button
                    class="bar"
                    type="button"
                    [attr.aria-pressed]="stars() === c.stars"
                    [disabled]="!c.reviews && stars() !== c.stars"
                    (click)="only(stars() === c.stars ? null : c.stars)"
                  >
                    <span class="n-stars">{{ c.stars === 1 ? ('1 star' | t) : ('{n} stars' | t: { n: c.stars }) }}</span>
                    <span class="track" aria-hidden="true">
                      <span class="fill" [style.width.%]="(100 * c.reviews) / r.summary.reviews"></span>
                    </span>
                    <span class="count">{{ c.reviews }}</span>
                  </button>
                </li>
              }
            </ul>
            <p class="m small">
              {{ 'Only people who bought it here can review it, and a person of the shop reads every review before it shows.' | t }}
            </p>
          </div>
          @if (r.stars) {
            <p class="only" role="status">
              {{ r.stars === 1 ? ('Only the reviews with 1 star.' | t) : ('Only the reviews with {stars} stars.' | t: { stars: r.stars }) }}
              <button class="lk" type="button" (click)="only(null)">{{ 'Show all reviews' | t }}</button>
            </p>
          }
          <ol class="cards" [class.dim]="page.isLoading()">
            @for (c of r.reviews; track c.id) {
              <li class="card">
                <p class="who">
                  <span class="face" aria-hidden="true">{{ c.name.charAt(0) }}</span>
                  <b>{{ c.name }}</b>
                </p>
                <h3 class="title">
                  <ui-stars [stars]="c.stars" />
                  @if (c.title) {
                    <span>{{ c.title }}</span>
                  }
                </h3>
                <p class="m small">
                  {{ '{placedOn} · Bought here' | t: { placedOn: placedOn(c.at) } }}{{ c.colour ? ' · ' + c.colour : '' }}{{ c.size ? ' · ' + ('Size {size}' | t: { size: c.size }) : '' }}
                </p>
                @if (c.words) {
                  <p class="words">{{ c.words }}</p>
                }
                @if (c.photos.length) {
                  <ul class="photos">
                    @for (p of c.photos; track p.id; let i = $index) {
                      <li>
                        <button
                          class="thumb"
                          type="button"
                          [attr.aria-label]="'Photo {n} of {count} by {name}' | t: { n: i + 1, count: c.photos.length, name: c.name }"
                          (click)="look(p)"
                        >
                          <ui-photo [picture]="p" sizes="96px" [quiet]="true" />
                        </button>
                      </li>
                    }
                  </ul>
                }
                @if (c.answer) {
                  <div class="answer">
                    <p class="l">{{ c.answeredAt ? ('Answer from {shopName}, {placedOn}' | t: { shopName: shopName(), placedOn: placedOn(c.answeredAt) }) : ('Answer from {shopName}' | t: { shopName: shopName() }) }}</p>
                    <p class="words">{{ c.answer }}</p>
                  </div>
                }
              </li>
            } @empty {
              <li class="m">{{ 'No reviews with so many stars.' | t }}</li>
            }
          </ol>
          @if (r.pages > 1) {
            <nav class="pager" [attr.aria-label]="'Pages of reviews' | t">
              <button class="btn s" type="button" [disabled]="r.page <= 1 || page.isLoading()" (click)="go(r.page - 1)">
                <ui-icon name="back" />{{ 'Newer' | t }}
              </button>
              <span class="m">{{ 'Page {page} of {pages}' | t: { page: r.page, pages: r.pages } }}</span>
              <button
                class="btn s"
                type="button"
                [disabled]="r.page >= r.pages || page.isLoading()"
                (click)="go(r.page + 1)"
              >
                {{ 'Older' | t }}<ui-icon class="turn" name="back" />
              </button>
            </nav>
          }
        }
        @if (page.error()) {
          <p class="err" role="status">
            {{ 'That did not work.' | t }} <button class="lk" type="button" (click)="page.reload()">{{ 'Try again' | t }}</button>
          </p>
        }
      } @else if (page.error()) {
        <p class="m">
          {{ 'The reviews cannot be shown just now.' | t }}
          <button class="lk" type="button" (click)="page.reload()">{{ 'Try again' | t }}</button>
        </p>
      } @else {
        <p class="m">{{ 'Loading the reviews…' | t }}</p>
      }
    </section>

    <dialog #viewer class="viewer" [attr.aria-label]="'Photo' | t" (click)="beside($event)">
      @if (looking(); as p) {
        <ui-photo [picture]="p" sizes="(max-width: 900px) 100vw, 900px" [style.aspect-ratio]="p.width / p.height" />
      }
      <button class="ib shut" type="button" [attr.aria-label]="'Close' | t" (click)="viewer.close()">
        <ui-icon name="close" />
      </button>
    </dialog>
  `,
  styles: `
    :host {
      display: block;
      margin-top: clamp(32px, 6vw, 64px);
    }
    .reviews {
      display: grid;
      gap: 20px;
    }
    p,
    h2,
    h3,
    ol,
    ul {
      margin: 0;
    }
    .top {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
    }
    h2:focus {
      outline: 0;
    }
    .sum {
      display: grid;
      grid-template-columns: auto minmax(0, 1fr);
      gap: 12px 32px;
      align-items: center;
      max-width: 760px;
    }
    .avg {
      display: flex;
      align-items: center;
      gap: 12px;
    }
    .avg > span {
      display: grid;
      gap: 4px;
    }
    .big {
      font-size: 44px;
      line-height: 1;
      font-weight: 800;
      letter-spacing: -0.03em;
      font-variant-numeric: tabular-nums;
    }
    .bars {
      list-style: none;
      padding: 0;
      display: grid;
    }
    .bar {
      display: grid;
      grid-template-columns: 4.5em minmax(0, 1fr) 2.5em;
      align-items: center;
      gap: 12px;
      width: 100%;
      min-height: var(--tap);
      padding: 0 8px;
      border-radius: var(--radius);
      font-size: 14px;
      text-align: left;
    }
    .bar[aria-pressed='true'] {
      background: var(--tint);
      font-weight: 600;
    }
    .bar:disabled {
      cursor: default;
      color: var(--mut);
    }
    .track {
      height: 10px;
      border-radius: var(--round);
      background: var(--s3);
      overflow: hidden;
    }
    .fill {
      display: block;
      height: 100%;
      border-radius: inherit;
      background: light-dark(#c2410c, #fb923c);
      transition: width var(--t-move) var(--ease);
    }
    .count {
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    .sum .small {
      grid-column: 1 / -1;
    }
    .small {
      font-size: 14px;
      line-height: 20px;
    }
    .only {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0 12px;
    }
    .cards {
      list-style: none;
      padding: 0;
      display: grid;
      gap: 12px;
      max-width: 760px;
      transition: opacity var(--t-press) ease-out;
    }
    .cards.dim {
      opacity: 0.5;
    }
    .card {
      display: grid;
      gap: 8px;
      padding: 16px 0 20px;
      border-bottom: 1px solid var(--line);
    }
    .who {
      display: flex;
      align-items: center;
      gap: 10px;
    }
    .face {
      width: 32px;
      height: 32px;
      border-radius: 50%;
      display: grid;
      place-items: center;
      background: var(--tint);
      color: var(--acc);
      font-weight: 700;
      text-transform: uppercase;
    }
    .title {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 4px 10px;
      font-size: 17px;
      line-height: 24px;
      font-weight: 700;
    }
    .words {
      white-space: pre-line;
      overflow-wrap: anywhere;
    }
    .photos {
      list-style: none;
      padding: 0;
      display: flex;
      flex-wrap: wrap;
      gap: 8px;
    }
    .thumb {
      display: block;
      width: 88px;
      border-radius: var(--radius);
      transition: transform var(--t-press) ease-out;
    }
    .thumb:active {
      transform: scale(0.96);
    }
    .answer {
      display: grid;
      gap: 4px;
      margin-top: 4px;
      padding: 12px 16px;
      border-left: 3px solid var(--acc);
      border-radius: 0 var(--radius) var(--radius) 0;
      background: var(--tint);
    }
    .pager {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 12px 16px;
    }
    .turn {
      transform: scaleX(-1);
    }
    .viewer {
      width: min(900px, 100% - 32px);
      max-height: calc(100dvh - 32px);
      padding: 0;
      border: 0;
      border-radius: var(--radius-l);
      background: var(--s2);
      overflow: auto;
    }
    .viewer::backdrop {
      background: #000a;
    }
    .viewer ui-photo {
      --fit: contain;
      border-radius: 0;
      max-height: calc(100dvh - 32px);
      margin-inline: auto;
    }
    .shut {
      position: absolute;
      top: 8px;
      right: 8px;
      background: var(--s2);
      box-shadow: var(--lift);
    }
    @media (max-width: 640px) {
      .sum {
        grid-template-columns: minmax(0, 1fr);
      }
    }
    @media (hover: hover) {
      .bar:hover:not(:disabled) {
        background: var(--s3);
      }
      .thumb:hover {
        transform: translateY(-2px);
      }
    }
  `,
})
export class ProductReviews {
  readonly slug = input.required<string>();

  private readonly reviews = inject(Reviews);
  private readonly shop = inject(Shop);
  private readonly injector = inject(Injector);
  private readonly heading = viewChild.required<ElementRef<HTMLElement>>('heading');
  private readonly viewer = viewChild.required<ElementRef<HTMLDialogElement>>('viewer');

  /** Only the reviews with so many stars, or all of them. Another product shows all of its reviews. */
  protected readonly stars = linkedSignal<string, number | null>({ source: this.slug, computation: () => null });
  protected readonly number = linkedSignal<string, number>({ source: this.slug, computation: () => 1 });

  /** The first page comes along with the page of the product, so it shows at once. */
  protected readonly page = resource({
    id: 'product-reviews',
    params: () => ({ slug: this.slug(), stars: this.stars(), page: this.number() }),
    loader: ({ params, abortSignal }) => this.reviews.shown(params.slug, params.stars, params.page, abortSignal),
  });

  /** The page of reviews on the screen: the one before stays while the next one comes, for the same product. */
  protected readonly shown = linkedSignal<{ slug: string; page?: ReviewsPage }, ReviewsPage | undefined>({
    source: () => ({ slug: this.slug(), page: this.page.hasValue() ? this.page.value() : undefined }),
    computation: (now, before) => now.page ?? (before?.source.slug === now.slug ? before.value : undefined),
  });

  protected readonly average = computed(() => this.shown()?.summary.average.toFixed(1) ?? '');
  protected readonly shopName = computed(() => this.shop.info()?.name ?? 'the shop');
  protected readonly looking = signal<Picture | null>(null);

  protected readonly placedOn = placedOn;

  protected only(stars: number | null): void {
    this.stars.set(stars);
    this.number.set(1);
  }

  /** Another page of reviews starts at its top. */
  protected go(page: number): void {
    this.number.set(page);
    afterNextRender(() => this.heading().nativeElement.focus({ preventScroll: false }), { injector: this.injector });
  }

  protected look(photo: Picture): void {
    this.looking.set(photo);
    this.viewer().nativeElement.showModal();
  }

  /**
   * A tap beside the photo, on the dim page, closes it; a tap on it is left to what was tapped. It gives back nothing
   * on purpose: when a handler in a template gives back false, Angular cancels the tap.
   */
  protected beside(event: MouseEvent): void {
    const viewer = this.viewer().nativeElement;
    if (event.target === viewer) viewer.close();
  }
}
