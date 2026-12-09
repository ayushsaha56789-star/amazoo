import { isPlatformBrowser } from '@angular/common';
import { Component, effect, inject, PLATFORM_ID, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { type ComplaintRow, Icon, type Shopper, Sentence } from 'ui';

import { Account } from '../core/account';
import { Refused } from '../core/api';
import { Complaints } from '../core/complaints';
import { placedOn } from '../orders/when';
import { about, PROGRESS } from './words';
import { T, Tx, injectWords } from '../words/t';

/**
 * "Your complaints", newest first, with the button to make one. They are kept with the account, so a guest signs in
 * first. Only the browser asks: the page from the server waits for it.
 */
@Component({
  selector: 'shop-complaints',
  imports: [RouterLink, Icon, T, Sentence, Tx],
  template: `
    <div class="in page">
      <h1 class="d" tabindex="-1">{{ 'Your complaints' | t }}</h1>
      @if (!account.signedIn()) {
        <div class="panel lone" animate.enter="rise">
          <span class="mark" aria-hidden="true"><ui-icon name="talk" /></span>
          <p class="h">{{ 'Please sign in first.' | t }}</p>
          <p class="m">{{ 'Your complaints are kept with your mobile number, and we text you about each one.' | t }}</p>
          <a class="btn p" routerLink="/account">{{ 'Sign in' | t }}</a>
        </div>
      } @else {
        @let list = complaints();
        @if (!list) {
          @if (failed(); as f) {
            <div class="panel lone" animate.enter="rise">
              <p class="err" role="status">{{ f | tx }}</p>
              <button class="btn" type="button" (click)="load()">{{ 'Try again' | t }}</button>
            </div>
          } @else {
            <p class="m wait">{{ 'One moment…' | t }}</p>
          }
        } @else {
          <div class="lead" animate.enter="rise">
            <p class="m">{{ 'A person answers every complaint within 48 hours, and we resolve it within one month.' | t }}</p>
            <a class="btn p" routerLink="/complaints/new">{{ 'Make a complaint' | t }}</a>
          </div>
          @if (!list.length) {
            <div class="panel lone" animate.enter="rise">
              <span class="mark" aria-hidden="true"><ui-icon name="talk" /></span>
              <p class="h">{{ 'No complaints.' | t }}</p>
              <p class="m">{{ 'When something went wrong and was not put right, tell us here. Our answers show here too.' | t }}</p>
            </div>
          } @else {
            <ol class="cards">
              @for (c of list; track c.number) {
                <li class="panel card" animate.enter="rise" [style.animation-delay.ms]="$index < 8 ? $index * 40 : 0">
                  <div class="top">
                    <h2 class="h">
                      <a class="go" [routerLink]="['/complaints', c.number]">
                        <ui-t [text]="'Complaint {0}' | t"><ng-template><span class="number">{{ c.number }}</span></ng-template></ui-t>
                      </a>
                    </h2>
                    <span class="state" [attr.data-state]="c.state">{{ PROGRESS[c.state] | tx }}</span>
                  </div>
                  <p class="m small">
                    {{ c.order ? ('{about}, order {order} · Made {placedOn}' | t: { about: about(c.about), order: c.order, placedOn: placedOn(c.madeAt) }) : ('{about} · Made {placedOn}' | t: { about: about(c.about), placedOn: placedOn(c.madeAt) }) }}
                  </p>
                  <p class="first">{{ c.first }}</p>
                </li>
              }
            </ol>
          }
        }
      }
    </div>
  `,
  styles: `
    .page {
      display: grid;
      gap: 20px;
      align-content: start;
      padding-block: clamp(24px, 5vw, 56px);
    }
    p {
      margin: 0;
    }
    .lone {
      display: grid;
      gap: 12px;
      justify-items: start;
      width: min(100%, 480px);
    }
    .mark {
      width: 48px;
      height: 48px;
      border-radius: 50%;
      background: var(--s1);
      display: grid;
      place-items: center;
    }
    .mark ui-icon {
      width: 24px;
      height: 24px;
    }
    .lead {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 12px 24px;
    }
    .cards {
      list-style: none;
      margin: 0;
      padding: 0;
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 340px), 1fr));
      gap: 16px;
    }
    .card {
      position: relative;
      display: grid;
      gap: 8px;
      align-content: start;
      transition: border-color var(--t-fade) ease-out;
    }
    .card:has(.go:focus-visible) {
      outline: 2px solid var(--acc);
      outline-offset: 2px;
    }
    .top {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: baseline;
      gap: 4px 12px;
    }
    .top .h {
      margin: 0;
      font-size: 17px;
      line-height: 24px;
    }
    .go {
      /* 44 pixels high by itself as well, without moving the line it is on */
      display: inline-block;
      padding-block: 10px;
      margin-block: -10px;
      text-decoration: none;
    }
    .go:focus-visible {
      outline: 0;
    }
    /* the whole card is the link: the number is what a screen reader says */
    .go::after {
      content: '';
      position: absolute;
      inset: 0;
      border-radius: var(--radius);
    }
    .number {
      font-variant-numeric: tabular-nums;
      letter-spacing: 0.02em;
    }
    .state {
      font-size: 14px;
      line-height: 20px;
      font-weight: 600;
      padding: 2px 10px;
      border-radius: 999px;
      background: var(--s1);
      white-space: nowrap;
    }
    .state[data-state='CLOSED'] {
      background: none;
      color: var(--mut);
      padding-inline: 0;
    }
    .first {
      overflow-wrap: anywhere;
      display: -webkit-box;
      -webkit-box-orient: vertical;
      -webkit-line-clamp: 2;
      line-clamp: 2;
      overflow: hidden;
    }
    .small {
      font-size: 14px;
      line-height: 20px;
    }
    .wait {
      animation: wait 0.6s 0.3s ease-in-out infinite alternate both;
    }
    @media (hover: hover) {
      .card:hover {
        border-color: var(--bold);
      }
    }
  `,
})
export class ComplaintsScreen {
  private readonly words = injectWords();

  protected readonly account = inject(Account);
  private readonly shop = inject(Complaints);

  /** Null until the server has said. */
  protected readonly complaints = signal<ComplaintRow[] | null>(null);
  protected readonly failed = signal('');

  protected readonly PROGRESS = PROGRESS;
  protected readonly about = about;
  protected readonly placedOn = placedOn;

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
      const list = await this.shop.mine();
      if (mine === this.asked) this.complaints.set(list);
    } catch (e) {
      if (mine !== this.asked) return;
      // a list that was there stays; only a page with none says what went wrong
      if (!this.complaints()) this.failed.set(e instanceof Refused ? e.message : this.words.t('That did not work. Please try again.'));
    }
  }
}
