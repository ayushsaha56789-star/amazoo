import { Component, computed, inject, input, RESPONSE_INIT } from '@angular/core';
import { RouterLink } from '@angular/router';
import { type SellerPage, Stars } from 'ui';

import { Shop } from '../core/shop';
import { call } from '../pages/words';
import { injectWords, T } from '../words/t';

/** A seller the shop does not know, or the shop itself, which the help page shows. */
@Component({
  selector: 'shop-seller-gone',
  imports: [RouterLink, T],
  template: `
    <div class="in plain">
      <h1 class="d" tabindex="-1">{{ 'This seller is not here' | t }}</h1>
      <p class="m">{{ 'The address may have a mistake in it.' | t }}</p>
      <a class="btn p" routerLink="/">{{ 'Go to the shop' | t }}</a>
    </div>
  `,
  styleUrl: '../pages/plain.css',
})
export class SellerGone {
  constructor() {
    const answer = inject(RESPONSE_INIT, { optional: true });
    if (answer) answer.status = 404;
  }
}

/**
 * Another business that sells on the shop, as the e-commerce rules ask a marketplace to show it: its name and the
 * business behind it, the address it sends from, its GSTIN and Udyam number, its customer care, and the grievance
 * officer who answers complaints. The seller wrote the contacts on their page of the admin website; the rest is what
 * the shop checked before it said yes. Shoppers' names and numbers are never on it.
 */
@Component({
  selector: 'shop-seller',
  imports: [RouterLink, SellerGone, Stars, T],
  template: `
    @if (seller(); as s) {
      <div class="in page">
        <div class="top">
          <h1 class="d" tabindex="-1">{{ s.name }}</h1>
          @if (s.selling && since(); as d) {
            <p class="m">{{ 'Sells on {shop} since {since}.' | t: { shop: shop.info()?.name ?? '', since: d } }}</p>
          } @else if (!s.selling) {
            <p class="m">{{ 'This seller does not sell here any more. Orders you have from them are still looked after.' | t }}</p>
          }
          <p class="m rated">
            @if (s.rating.ratings; as n) {
              <ui-stars [stars]="s.rating.average" />
              {{ (n === 1 ? '{average} of 5, from 1 buyer' : '{average} of 5, from {n} buyers') | t: { average: s.rating.average.toFixed(1), n } }}
            } @else {
              {{ 'No buyer has rated this seller yet.' | t }}
            }
          </p>
        </div>

        <section class="panel" aria-labelledby="who">
          <h2 class="h" id="who">{{ 'Who sells' | t }}</h2>
          <dl class="ways">
            <div>
              <dt>{{ 'Business' | t }}</dt>
              <dd>{{ s.business }}</dd>
            </div>
            <div>
              <dt>{{ 'Address' | t }}</dt>
              <dd>{{ s.address }}</dd>
            </div>
            <div>
              <dt>{{ 'GSTIN' | t }}</dt>
              <dd>{{ s.gstin }}</dd>
            </div>
            @if (s.udyam) {
              <div>
                <dt>{{ 'Udyam number' | t }}</dt>
                <dd>{{ s.udyam }}</dd>
              </div>
            }
          </dl>
        </section>

        <section class="panel" aria-labelledby="care">
          <h2 class="h" id="care">{{ 'Talk to the seller' | t }}</h2>
          <dl class="ways">
            <div>
              <dt>{{ 'Phone' | t }}</dt>
              <dd><a class="lk" [href]="call(s.carePhone)">{{ s.carePhone }}</a></dd>
            </div>
            <div>
              <dt>{{ 'Email' | t }}</dt>
              <dd><a class="lk" [href]="'mailto:' + s.careEmail">{{ s.careEmail }}</a></dd>
            </div>
            @if (s.website) {
              <div>
                <dt>{{ 'Website' | t }}</dt>
                <dd><a class="lk" [href]="s.website" rel="noopener nofollow" target="_blank">{{ s.website }}</a></dd>
              </div>
            }
          </dl>
        </section>

        <section class="panel" aria-labelledby="grievance">
          <h2 class="h" id="grievance">{{ 'Complaints' | t }}</h2>
          <dl class="ways">
            <div>
              <dt>{{ 'Grievance officer' | t }}</dt>
              <dd>{{ s.officerName }}, {{ s.officerDesignation }}</dd>
            </div>
            @if (s.officerPhone) {
              <div>
                <dt>{{ 'Phone' | t }}</dt>
                <dd><a class="lk" [href]="call(s.officerPhone)">{{ s.officerPhone }}</a></dd>
              </div>
            }
            @if (s.officerEmail) {
              <div>
                <dt>{{ 'Email' | t }}</dt>
                <dd><a class="lk" [href]="'mailto:' + s.officerEmail">{{ s.officerEmail }}</a></dd>
              </div>
            }
          </dl>
          <p class="m">{{ 'You may also make a complaint to us about anything you ordered here: a person answers within 48 hours.' | t }}</p>
          <div class="acts">
            <a class="btn" routerLink="/complaints/new">{{ 'Make a complaint' | t }}</a>
            <a class="lk" routerLink="/help">{{ 'Help and contact' | t }}</a>
          </div>
        </section>
      </div>
    } @else {
      <shop-seller-gone />
    }
  `,
  styles: `
    .page {
      display: grid;
      gap: 20px;
      align-content: start;
      padding-block: clamp(24px, 5vw, 56px);
    }
    .page > * {
      max-width: 760px;
    }
    h1,
    h2,
    p {
      margin: 0;
    }
    .top,
    section {
      display: grid;
      gap: 12px;
    }
    .rated ui-stars {
      margin-right: 6px;
    }
    .ways {
      display: grid;
      gap: 8px;
      margin: 0;
    }
    .ways div {
      display: grid;
      grid-template-columns: 10em 1fr;
      gap: 0 16px;
      align-items: baseline;
    }
    dt {
      color: var(--mut);
    }
    dd {
      margin: 0;
      overflow-wrap: anywhere;
    }
    .acts {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 8px 20px;
    }
    @media (max-width: 560px) {
      .ways div {
        grid-template-columns: 1fr;
      }
    }
  `,
})
export class SellerScreen {
  /** The seller, or null for a number the shop does not know. */
  readonly seller = input.required<SellerPage | null>();
  /** "Sells on Amazoo since…": the shop's name as the owner wrote it. */
  protected readonly shop = inject(Shop);

  private readonly words = injectWords();

  /** "December 2026", in the language the shop speaks. */
  protected readonly since = computed(() => {
    const day = this.seller()?.since;
    if (!day) return null;
    const [year, month] = day.split('-').map(Number);
    return new Intl.DateTimeFormat(this.words.language() === 'hi' ? 'hi-IN' : 'en-IN', {
      month: 'long',
      year: 'numeric',
      timeZone: 'UTC',
    }).format(new Date(Date.UTC(year, month - 1, 1)));
  });

  protected readonly call = call;
}
