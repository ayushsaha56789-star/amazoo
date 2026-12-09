import { isPlatformBrowser } from '@angular/common';
import {
  afterNextRender,
  Component,
  computed,
  effect,
  inject,
  Injector,
  input,
  PLATFORM_ID,
  signal,
  untracked,
} from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Icon, Messages, type MyReview, Photo, type ReviewStart, type Shopper, STAR, Sentence } from 'ui';

import { Account } from '../core/account';
import { Refused } from '../core/api';
import { Wrong } from '../core/orders';
import { Reviews } from '../core/reviews';
import { placedOn } from '../orders/when';
import { STATES } from './words';
import { T, Tx, injectWords, w } from '../words/t';

/** The boxes of the form, in the order they are on the page: the first one that is wrong gets the focus. */
const BOXES = ['stars', 'title', 'words', 'name'] as const;

/** What each number of stars means, as the form says it next to the stars. */
const MEANING = ['', w('Bad'), w('Poor'), w('All right'), w('Good'), w('Great')];

/**
 * Writing the review of a product the shopper received, or changing it: stars, a title and words if they like, and the
 * name to show above it; once it is sent, up to 4 photos. A person of the shop reads every review, and every change of
 * it, before it shows, by the rules on the page. The review can be deleted with its photos at any time.
 */
@Component({
  selector: 'shop-write-review',
  imports: [RouterLink, Icon, Photo, T, Sentence, Tx],
  template: `
    <div class="in page">
      <a class="lk back" [routerLink]="['/p', slug()]"><ui-icon name="back" />{{ 'Back to the product' | t }}</a>
      <h1 class="d" tabindex="-1">{{ review() ? ('Your review' | t) : ('Write a review' | t) }}</h1>
      @if (!account.signedIn()) {
        <div class="panel lone" animate.enter="rise">
          <p class="h">{{ 'Please sign in first.' | t }}</p>
          <p class="m">
            {{ 'Sign in with the mobile number of your order: only people who bought a product here review it.' | t }}
          </p>
          <a class="btn p" routerLink="/account">{{ 'Sign in' | t }}</a>
        </div>
      } @else if (start(); as st) {
        <div class="what" animate.enter="rise">
          @if (st.picture; as pic) {
            <ui-photo class="pic" [picture]="pic" sizes="72px" [quiet]="true" />
          }
          <p>
            <b>{{ st.product }}</b>
            @if (st.colour || st.size) {
              <br /><span class="m small">{{ bought(st) }}</span>
            }
          </p>
        </div>
        @if (st.notYet && !review()) {
          <div class="panel lone" animate.enter="rise">
            <p>{{ st.notYet | tx }}</p>
            <a class="btn" routerLink="/orders">{{ 'Your orders' | t }}</a>
          </div>
        } @else {
          @if (review(); as mine) {
            <div class="panel state" [attr.data-state]="mine.state" role="status" animate.enter="rise">
              <p class="h">{{ STATES[mine.state] | tx }}</p>
              @switch (mine.state) {
                @case ('WAITING') {
                  <p class="m">{{ 'It shows on the page of the product once a person of the shop has read it.' | t }}</p>
                }
                @case ('SHOWN') {
                  <p class="m">
                    <ui-t [text]="'Everybody can read it on {0}.' | t"><ng-template><a class="lk" [routerLink]="['/p', slug()]">{{ 'the page of the product' | t }}</a></ng-template></ui-t>
                  </p>
                }
                @case ('HIDDEN') {
                  <p>{{ mine.reason | tx }}</p>
                  <p class="m">{{ 'If you change it, we read it again.' | t }}</p>
                }
              }
              @if (mine.answer) {
                <div class="answer">
                  <p class="l">{{ mine.answeredAt ? ('Our answer, {placedOn}' | t: { placedOn: placedOn(mine.answeredAt) }) : ('Our answer' | t) }}</p>
                  <p class="words">{{ mine.answer }}</p>
                </div>
              }
            </div>
          }

          @let s = said();
          <form class="panel form" novalidate (submit)="$event.preventDefault(); send()" animate.enter="rise">
            <fieldset id="review-stars" tabindex="-1" aria-describedby="review-stars-said">
              <legend class="l">{{ 'Your stars' | t }}</legend>
              <div class="stars" (mouseleave)="pointed.set(0)">
                @for (n of FIVE; track n) {
                  <label class="star" [class.on]="n <= (pointed() || stars())" (mouseenter)="pointed.set(n)">
                    <input
                      class="unseen"
                      type="radio"
                      name="review-stars"
                      [value]="n"
                      [checked]="stars() === n"
                      (change)="stars.set(n)"
                    />
                    <svg viewBox="0 0 24 24" aria-hidden="true"><path [attr.d]="STAR" /></svg>
                    <span class="unseen">{{ n === 1 ? ('1 star, {meaning}' | t: { meaning: MEANING[n] }) : ('{n} stars, {meaning}' | t: { n, meaning: MEANING[n] }) }}</span>
                  </label>
                }
                <span class="meaning" aria-hidden="true">{{ MEANING[pointed() || stars()] | tx }}</span>
              </div>
              <p class="err said" id="review-stars-said">{{ s['stars'] | tx }}</p>
            </fieldset>

            <div class="field">
              <label class="l" for="review-title">{{ 'Title. You may leave this out' | t }}</label>
              <input
                #titleBox
                id="review-title"
                class="field-in"
                [attr.maxlength]="st.longestTitle"
                [value]="title()"
                (input)="title.set(titleBox.value)"
                [attr.aria-invalid]="s['title'] ? true : null"
                aria-describedby="review-title-said"
              />
              <p class="err said" id="review-title-said">{{ s['title'] | tx }}</p>
            </div>

            <div class="field">
              <label class="l" for="review-words">{{ 'Your review. You may leave this out' | t }}</label>
              <textarea
                #wordsBox
                id="review-words"
                class="field-in words"
                rows="6"
                [attr.maxlength]="st.longestWords"
                [value]="words()"
                (input)="words.set(wordsBox.value)"
                [attr.aria-invalid]="s['words'] ? true : null"
                aria-describedby="review-words-said review-words-hint"
              ></textarea>
              <p class="m small" id="review-words-hint">
                {{ 'What did you like, and what not? How did it arrive? Up to {toLocaleString} letters. Please leave out phone numbers, addresses and emails: we cannot show those.' | t: { toLocaleString: st.longestWords.toLocaleString('en-IN') } }}
              </p>
              <p class="err said" id="review-words-said">{{ s['words'] | tx }}</p>
            </div>

            <div class="field">
              <label class="l" for="review-name">{{ 'Your name, shown above the review' | t }}</label>
              <input
                #nameBox
                id="review-name"
                class="field-in name"
                autocomplete="given-name"
                [attr.maxlength]="st.longestName"
                [value]="name()"
                (input)="name.set(nameBox.value)"
                [attr.aria-invalid]="s['name'] ? true : null"
                aria-describedby="review-name-said review-name-hint"
              />
              <p class="m small" id="review-name-hint">{{ 'Everybody can read it, so a first name is enough.' | t }}</p>
              <p class="err said" id="review-name-said">{{ s['name'] | tx }}</p>
            </div>

            <div class="go">
              <button class="btn p" type="submit" [disabled]="busy()">
                {{ review() ? ('Send the change' | t) : ('Send the review' | t) }}
              </button>
            </div>
            @if (s['phone']; as p) {
              <p class="err" role="status">{{ p }} <a class="lk" routerLink="/account">{{ 'Sign in' | t }}</a></p>
            } @else if (wrong(); as w) {
              <p class="err" role="status">{{ w | tx }}</p>
            }
          </form>

          @if (review(); as mine) {
            <section class="panel photos" aria-labelledby="photos-heading" animate.enter="rise">
              <h2 class="h" id="photos-heading">{{ 'Photos' | t }}</h2>
              <p class="m">
                {{ 'Up to {mostPhotos} photos of what you received. We read each one before it shows, and we keep nothing of where or when it was taken.' | t: { mostPhotos: st.mostPhotos } }}
              </p>
              @if (mine.photos.length) {
                <ul class="shots">
                  @for (p of mine.photos; track p.id; let i = $index) {
                    <li>
                      <ui-photo [picture]="p" sizes="120px" [quiet]="true" />
                      <button
                        class="btn s"
                        type="button"
                        [disabled]="busy()"
                        [attr.aria-label]="'Remove photo {n}' | t: { n: i + 1 }"
                        (click)="removePhoto(p.id)"
                      >
                        <ui-icon name="bin" />{{ 'Remove' | t }}
                      </button>
                    </li>
                  }
                </ul>
              }
              @if (mine.photos.length < st.mostPhotos) {
                <label class="btn add" [class.off]="busy()">
                  <input
                    #files
                    class="unseen"
                    type="file"
                    accept="image/jpeg,image/png,image/webp"
                    multiple
                    [disabled]="busy()"
                    (change)="addPhotos(files)"
                  />
                  <ui-icon name="plus" />{{ sending() ? ('Sending the photo…' | t) : ('Add photos' | t) }}
                </label>
              }
              <p class="err said" role="status">{{ photoWrong() | tx }}</p>
            </section>

            <section class="panel gone" aria-labelledby="delete-heading" animate.enter="rise">
              <h2 class="h" id="delete-heading">{{ 'Delete the review' | t }}</h2>
              @if (deleting()) {
                <p>{{ 'The review and its photos go for good.' | t }}</p>
                <div class="go">
                  <button class="btn del" type="button" [disabled]="busy()" (click)="delete()">{{ 'Delete it' | t }}</button>
                  <button class="btn" type="button" [disabled]="busy()" (click)="deleting.set(false)">{{ 'Keep it' | t }}</button>
                </div>
              } @else {
                <p class="m">{{ 'You can delete it with its photos at any time.' | t }}</p>
                <button class="btn" type="button" (click)="deleting.set(true)"><ui-icon name="bin" />{{ 'Delete' | t }}</button>
              }
            </section>
          }

          <aside class="panel rules" aria-labelledby="rules-heading" animate.enter="rise">
            <h2 class="h" id="rules-heading">{{ 'How we read reviews' | t }}</h2>
            <ul>
              @for (r of st.rules; track r) {
                <li [class.reason]="r.startsWith('• ')">{{ (r.startsWith('• ') ? r.slice(2) : r) | tx }}</li>
              }
            </ul>
          </aside>
        }
      } @else if (failed(); as f) {
        <div class="panel lone" animate.enter="rise">
          <p class="err" role="status">{{ f | tx }}</p>
          <button class="btn" type="button" (click)="load()">{{ 'Try again' | t }}</button>
        </div>
      } @else {
        <p class="m wait">{{ 'One moment…' | t }}</p>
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
    .page > * {
      max-width: 760px;
    }
    .back {
      justify-self: start;
      display: inline-flex;
      align-items: center;
      gap: 6px;
    }
    h1,
    h2,
    p,
    ul {
      margin: 0;
    }
    h1:focus,
    fieldset:focus {
      outline: 0;
    }
    .lone {
      display: grid;
      gap: 12px;
      justify-items: start;
      width: min(100%, 480px);
    }
    .what {
      display: flex;
      align-items: center;
      gap: 14px;
    }
    .pic {
      width: 72px;
      flex: none;
    }
    .state,
    .photos,
    .gone,
    .rules {
      display: grid;
      gap: 10px;
      justify-items: start;
    }
    .state[data-state='SHOWN'] {
      border-color: var(--acc);
    }
    .state[data-state='HIDDEN'] {
      border-color: var(--sig);
    }
    .answer {
      display: grid;
      gap: 4px;
      padding: 12px 16px;
      border-left: 3px solid var(--acc);
      border-radius: 0 var(--radius) var(--radius) 0;
      background: var(--tint);
      justify-self: stretch;
    }
    .words {
      white-space: pre-line;
      overflow-wrap: anywhere;
    }
    .form {
      display: grid;
      gap: 16px;
      justify-items: start;
    }
    fieldset {
      border: 0;
      margin: 0;
      padding: 0;
      min-width: 0;
      width: 100%;
      display: grid;
      gap: 8px;
    }
    legend {
      padding: 0;
      margin-bottom: 8px;
    }
    .stars {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: 2px;
    }
    .star {
      position: relative;
      display: grid;
      place-items: center;
      width: var(--tap);
      height: var(--tap);
      border-radius: var(--radius);
      cursor: pointer;
    }
    .star:has(input:focus-visible) {
      outline: 2px solid var(--acc);
      outline-offset: 2px;
    }
    .star svg {
      width: 34px;
      height: 34px;
      fill: none;
      stroke: var(--bold);
      stroke-width: 1.5;
      stroke-linejoin: round;
      transition:
        fill var(--t-press) ease-out,
        stroke var(--t-press) ease-out,
        transform var(--t-press) ease-out;
    }
    .star.on svg {
      fill: light-dark(#c2410c, #fb923c);
      stroke: light-dark(#c2410c, #fb923c);
    }
    .star:active svg {
      transform: scale(0.88);
    }
    .meaning {
      margin-left: 10px;
      font-weight: 600;
    }
    .field {
      display: grid;
      gap: 6px;
      width: 100%;
    }
    .name {
      max-width: 320px;
    }
    textarea.words {
      height: auto;
      min-height: 160px;
      padding: 12px 14px;
      resize: vertical;
      font: inherit;
      white-space: pre-wrap;
    }
    .said,
    .small {
      font-size: 14px;
      line-height: 20px;
    }
    .said:empty {
      display: none;
    }
    .go {
      display: flex;
      flex-wrap: wrap;
      gap: 8px 12px;
    }
    .shots {
      list-style: none;
      padding: 0;
      display: flex;
      flex-wrap: wrap;
      gap: 12px;
    }
    .shots li {
      display: grid;
      gap: 6px;
      width: 120px;
    }
    .add {
      cursor: pointer;
    }
    .add:has(input:focus-visible) {
      outline: 2px solid var(--acc);
      outline-offset: 2px;
    }
    .add.off {
      opacity: 0.5;
      cursor: not-allowed;
    }
    .btn.del {
      background: var(--sig);
      border-color: transparent;
      color: var(--s2);
    }
    .rules ul {
      display: grid;
      gap: 6px;
      padding-left: 20px;
    }
    .rules li {
      list-style: none;
      margin-left: -20px;
    }
    .rules li.reason {
      list-style: disc;
      margin-left: 0;
    }
    .wait {
      animation: wait 0.6s 0.3s ease-in-out infinite alternate both;
    }
  `,
})
export class WriteReviewScreen {
  /** From the address: the product. */
  readonly slug = input.required<string>();

  protected readonly account = inject(Account);
  private readonly reviews = inject(Reviews);
  private readonly messages = inject(Messages);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  /** The shop's words: "words" are the ones typed here. */
  private readonly wording = injectWords();

  /** Null until the server has said. */
  protected readonly start = signal<ReviewStart | null>(null);
  protected readonly failed = signal('');
  protected readonly review = computed(() => this.start()?.review ?? null);

  protected readonly stars = signal(0);
  /** The star the pointer is on, which the stars follow until it leaves them. */
  protected readonly pointed = signal(0);
  protected readonly title = signal('');
  protected readonly words = signal('');
  protected readonly name = signal('');

  protected readonly busy = signal(false);
  protected readonly sending = signal(false);
  protected readonly deleting = signal(false);
  /** What the server said of each box, such as {words: "…"}. */
  protected readonly said = signal<Readonly<Record<string, string>>>({});
  protected readonly wrong = signal('');
  protected readonly photoWrong = signal('');

  protected readonly FIVE = [1, 2, 3, 4, 5];
  protected readonly MEANING = MEANING;
  protected readonly STAR = STAR;
  protected readonly STATES = STATES;
  protected readonly placedOn = placedOn;

  /** Each load is its own: an answer to an older question does not overwrite a newer one. */
  private asked = 0;

  constructor() {
    if (!isPlatformBrowser(inject(PLATFORM_ID))) return;
    // another product in the address
    effect(() => {
      this.slug();
      untracked(() => void this.load());
    });
    // signed in or out in another tab, or the tab seen again: the page follows the account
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
      const start = await this.reviews.start(this.slug());
      if (mine !== this.asked) return;
      this.start.set(start);
      this.fill(start.review ?? null, start.name);
    } catch (e) {
      if (mine !== this.asked) return;
      this.start.set(null);
      this.failed.set(e instanceof Refused ? e.message : this.wording.t('That did not work. Please try again.'));
    }
  }

  protected bought(st: ReviewStart): string {
    return [st.colour, st.size ? this.wording.t('size {size}', { size: st.size }) : ''].filter(Boolean).join(', ');
  }

  protected async send(): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.said.set({});
    this.wrong.set('');
    const before = this.review();
    try {
      const sent = await this.reviews.write(this.slug(), {
        ...(this.stars() ? { stars: this.stars() } : {}),
        title: this.title(),
        words: this.words(),
        name: this.name(),
      });
      this.keep(sent, true);
      this.messages.say(
        sent.state === 'WAITING'
          ? before
            ? this.wording.t('Thank you. Your change shows once a person of the shop has read it.')
            : this.wording.t('Thank you. Your review shows once a person of the shop has read it.')
          : this.wording.t('Nothing changed.'),
      );
    } catch (e) {
      const fields = e instanceof Wrong ? e.fields : {};
      if (Object.keys(fields).length) {
        this.said.set(fields);
        this.focus(BOXES.find((b) => fields[b]));
      } else {
        this.wrong.set(e instanceof Refused ? e.message : this.wording.t('That did not work. Please try again.'));
      }
    } finally {
      this.busy.set(false);
    }
  }

  /** Sends the photos chosen, one after another, as long as there is room for them. */
  protected async addPhotos(box: HTMLInputElement): Promise<void> {
    const chosen = [...(box.files ?? [])];
    box.value = '';
    const room = (this.start()?.mostPhotos ?? 0) - (this.review()?.photos.length ?? 0);
    if (!chosen.length || this.busy()) return;
    this.busy.set(true);
    this.sending.set(true);
    this.photoWrong.set(
      chosen.length <= room
        ? ''
        : room === 1
          ? this.wording.t('Only 1 more photo fits.')
          : this.wording.t('Only {room} more photos fit.', { room }),
    );
    let added = 0;
    try {
      for (const file of chosen.slice(0, room)) {
        this.keep(await this.reviews.addPhoto(this.slug(), file));
        added++;
      }
    } catch (e) {
      this.photoWrong.set(e instanceof Refused ? e.message : this.wording.t('That did not work. Please try again.'));
    } finally {
      this.busy.set(false);
      this.sending.set(false);
    }
    if (added) {
      this.messages.say(
        added === 1
          ? this.wording.t('The photo was added. We read it before it shows.')
          : this.wording.t('The photos were added. We read it before it shows.'),
      );
    }
  }

  protected async removePhoto(id: string): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.photoWrong.set('');
    try {
      this.keep(await this.reviews.removePhoto(this.slug(), id));
      this.messages.say(this.wording.t('The photo was removed.'));
    } catch (e) {
      this.photoWrong.set(e instanceof Refused ? e.message : this.wording.t('That did not work. Please try again.'));
    } finally {
      this.busy.set(false);
    }
  }

  protected async delete(): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    try {
      await this.reviews.delete(this.slug());
      this.messages.say(this.wording.t('Your review was deleted, with its photos.'));
      void this.router.navigate(['/reviews'], { replaceUrl: true });
    } catch (e) {
      this.wrong.set(e instanceof Refused ? e.message : this.wording.t('That did not work. Please try again.'));
      this.deleting.set(false);
    } finally {
      this.busy.set(false);
    }
  }

  /**
   * The review as the server keeps it now. The boxes follow it only when it was sent from them: what is typed and not
   * sent yet stays while a photo is added or removed.
   */
  private keep(review: MyReview, refill = false): void {
    const start = this.start();
    if (start) this.start.set({ ...start, review, notYet: undefined });
    if (refill) this.fill(review, review.name);
  }

  private fill(review: MyReview | null, name: string): void {
    this.stars.set(review?.stars ?? 0);
    this.title.set(review?.title ?? '');
    this.words.set(review?.words ?? '');
    this.name.set(name);
  }

  private focus(box: string | undefined): void {
    if (!box) return;
    afterNextRender(() => document.getElementById(`review-${box}`)?.focus(), { injector: this.injector });
  }
}
