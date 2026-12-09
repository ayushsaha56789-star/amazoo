import { isPlatformBrowser } from '@angular/common';
import { Component, effect, inject, PLATFORM_ID, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Icon, type MyReviews, Photo, type Shopper, Stars, Sentence } from 'ui';

import { Account } from '../core/account';
import { Refused } from '../core/api';
import { Reviews } from '../core/reviews';
import { placedOn } from '../orders/when';
import { STATES } from './words';
import { T, Tx, injectWords } from '../words/t';

/**
 * "Your reviews": what the shopper received and has not reviewed yet, then what they wrote, the latest change first,
 * with where each review is. They are kept with the account, so a guest signs in first. Only the browser asks.
 */
@Component({
  selector: 'shop-my-reviews',
  imports: [RouterLink, Icon, Photo, Stars, T, Sentence, Tx],
  template: `
    <div class="in page">
      <h1 class="d" tabindex="-1">{{ 'Your reviews' | t }}</h1>
      @if (!account.signedIn()) {
        <div class="panel lone" animate.enter="rise">
          <p class="h">{{ 'Please sign in first.' | t }}</p>
          <p class="m">{{ 'Your reviews are kept with your mobile number.' | t }}</p>
          <a class="btn p" routerLink="/account">{{ 'Sign in' | t }}</a>
        </div>
      } @else {
        @let mine = list();
        @if (!mine) {
          @if (failed(); as f) {
            <div class="panel lone" animate.enter="rise">
              <p class="err" role="status">{{ f | tx }}</p>
              <button class="btn" type="button" (click)="load()">{{ 'Try again' | t }}</button>
            </div>
          } @else {
            <p class="m wait">{{ 'One moment…' | t }}</p>
          }
        } @else {
          @if (mine.toWrite.length) {
            <section class="part" aria-labelledby="to-write" animate.enter="rise">
              <h2 class="h" id="to-write">{{ 'Tell others what you think' | t }}</h2>
              <ul class="rows">
                @for (t of mine.toWrite; track t.slug) {
                  <li class="panel row">
                    @if (t.picture; as pic) {
                      <ui-photo class="pic" [picture]="pic" sizes="64px" [quiet]="true" />
                    }
                    <a class="name" [routerLink]="['/p', t.slug]">{{ t.product }}</a>
                    <a class="btn s" [routerLink]="['/review', t.slug]">{{ 'Write a review' | t }}</a>
                  </li>
                }
              </ul>
            </section>
          }
          <section class="part" aria-labelledby="written" animate.enter="rise">
            <h2 class="h" id="written">{{ 'Written by you' | t }}</h2>
            @if (!mine.written.length) {
              <p class="m">
                {{ 'No reviews yet. Once something you ordered was delivered, you can review it here or on its page.' | t }}
              </p>
            } @else {
              <ol class="rows">
                @for (r of mine.written; track r.slug) {
                  <li class="panel row written">
                    @if (r.picture; as pic) {
                      <ui-photo class="pic" [picture]="pic" sizes="64px" [quiet]="true" />
                    }
                    <div class="about">
                      <a class="name" [routerLink]="['/p', r.slug]">{{ r.product }}</a>
                      <p class="line">
                        <ui-stars [stars]="r.stars" />
                        @if (r.title) {
                          <b>{{ r.title }}</b>
                        }
                      </p>
                      <p class="m small">
                        <ui-t [text]="'{0} · Changed {placedOn}' | t: { placedOn: placedOn(r.changedAt) }"><ng-template><span class="state" [attr.data-state]="r.state">{{ STATES[r.state] | tx }}</span></ng-template></ui-t>{{ photos(r.photos.length) }}
                      </p>
                      @if (r.reason) {
                        <p class="small">{{ r.reason | tx }}</p>
                      }
                    </div>
                    <a
                      class="btn s"
                      [routerLink]="['/review', r.slug]"
                      [attr.aria-label]="'Change the review of {product}' | t: { product: r.product }"
                    >
                      {{ 'Change' | t }}
                    </a>
                  </li>
                }
              </ol>
            }
          </section>
          <p class="m small">
            <ui-icon name="tick" />{{ 'A person of the shop reads every review before it shows. You can change or delete yours at any time; deleting your account deletes them too.' | t }}
          </p>
        }
      }
    </div>
  `,
  styles: `
    .page {
      display: grid;
      gap: 24px;
      align-content: start;
      padding-block: clamp(24px, 5vw, 56px);
    }
    .page > * {
      max-width: 760px;
    }
    h1,
    h2,
    p,
    ul,
    ol {
      margin: 0;
    }
    .lone {
      display: grid;
      gap: 12px;
      justify-items: start;
      width: min(100%, 480px);
    }
    .part {
      display: grid;
      gap: 12px;
    }
    .rows {
      list-style: none;
      padding: 0;
      display: grid;
      gap: 12px;
    }
    .row {
      display: flex;
      align-items: center;
      gap: 14px;
      padding: 12px 16px;
    }
    .pic {
      width: 64px;
      flex: none;
    }
    .name {
      flex: 1;
      display: flex;
      align-items: center;
      min-height: var(--tap);
      font-weight: 600;
      text-decoration: none;
      overflow-wrap: anywhere;
    }
    .about {
      flex: 1;
      display: grid;
      gap: 4px;
      min-width: 0;
    }
    .line {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 4px 10px;
      overflow-wrap: anywhere;
    }
    .state {
      font-weight: 600;
      color: var(--ink);
    }
    .state[data-state='HIDDEN'] {
      color: var(--sig);
    }
    .small {
      font-size: 14px;
      line-height: 20px;
    }
    .small ui-icon {
      width: 16px;
      height: 16px;
      margin-right: 6px;
      vertical-align: -3px;
    }
    .wait {
      animation: wait 0.6s 0.3s ease-in-out infinite alternate both;
    }
    @media (max-width: 480px) {
      .row {
        flex-wrap: wrap;
      }
    }
    @media (hover: hover) {
      .name:hover {
        text-decoration: underline;
      }
    }
  `,
})
export class MyReviewsScreen {
  private readonly words = injectWords();

  protected readonly account = inject(Account);
  private readonly reviews = inject(Reviews);

  /** Null until the server has said. */
  protected readonly list = signal<MyReviews | null>(null);
  protected readonly failed = signal('');

  protected readonly STATES = STATES;
  protected readonly placedOn = placedOn;

  /** " · 2 photos", or nothing without photos. */
  protected photos(n: number): string {
    return n ? ' · ' + (n === 1 ? this.words.t('1 photo') : this.words.t('{n} photos', { n })) : '';
  }

  /** Each load is its own: an answer to an older question does not overwrite a newer one. */
  private asked = 0;

  constructor() {
    if (!isPlatformBrowser(inject(PLATFORM_ID))) return;
    void this.load();
    // signed in or out in another tab, or the tab seen again: the list follows the account
    let before: Shopper | null = null;
    effect(() => {
      const me = this.account.me();
      if (before && me && me !== before) untracked(() => void this.load());
      before = me;
    });
  }

  protected async load(): Promise<void> {
    const mine = ++this.asked;
    this.failed.set('');
    try {
      const list = await this.reviews.mine();
      if (mine === this.asked) this.list.set(list);
    } catch (e) {
      if (mine !== this.asked) return;
      if (!this.list()) this.failed.set(e instanceof Refused ? e.message : this.words.t('That did not work. Please try again.'));
    }
  }
}
