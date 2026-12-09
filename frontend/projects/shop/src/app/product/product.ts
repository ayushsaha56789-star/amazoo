import { Location } from '@angular/common';
import {
  Component,
  computed,
  effect,
  type ElementRef,
  inject,
  input,
  linkedSignal,
  makeStateKey,
  TransferState,
  viewChild,
} from '@angular/core';
import { Meta } from '@angular/platform-browser';
import { Router } from '@angular/router';
import { type Colour, Icon, isZero, Messages, type ProductPage, Rupees } from 'ui';

import { PriceWatch } from '../alerts/price-watch';
import { TellMe } from '../alerts/tell-me';
import { Counter } from '../cart/counter';
import { named } from '../core/alerts';
import { API_BASE } from '../core/api';
import { Pages } from '../core/pages';
import { takes } from '../core/press';
import { Shop } from '../core/shop';
import { Missing } from '../pages/missing';
import { SoldBy } from '../sell/sold-by';
import { Picks } from '../picks/picks';
import { ProductReviews } from '../reviews/product-reviews';
import { Heart } from '../wishlist/heart';
import { Chart } from './chart';
import { Gallery } from './gallery';
import { Moving } from './moving';
import { PinBox } from './pin-box';
import { T, Tx, injectWords } from '../words/t';

const TODAY = makeStateKey<string>('today');

@Component({
  selector: 'shop-product',
  imports: [Icon, Rupees, Missing, Chart, Gallery, Moving, PinBox, Counter, Heart, TellMe, PriceWatch, Picks, ProductReviews, SoldBy, T, Tx],
  templateUrl: './product.html',
  styleUrl: './product.css',
})
export class Product {
  private readonly words = injectWords();

  readonly product = input.required<ProductPage | null>();
  readonly colour = input<string>();
  readonly size = input<string>();

  protected readonly shop = inject(Shop);
  protected readonly pages = inject(Pages);
  private readonly location = inject(Location);
  private readonly router = inject(Router);
  private readonly messages = inject(Messages);
  private readonly meta = inject(Meta);

  /** The page as it is now: another PIN code gives another day. */
  protected readonly page = linkedSignal(() => this.product());
  protected readonly today = this.oneToday(inject(API_BASE) !== '', inject(TransferState));

  protected readonly chosen = linkedSignal<ProductPage | null, Colour | undefined>({
    source: this.product,
    computation: (p) =>
      p?.colours.find((c) => c.name === this.colour()) ?? p?.colours.find((c) => !c.soldOut) ?? p?.colours[0],
  });
  protected readonly picked = linkedSignal<ProductPage | null, string>({
    source: this.product,
    computation: (p) => {
      const ofColour = p?.choices.filter((c) => c.colour === this.chosen()?.name);
      return ofColour?.find((c) => c.size === this.size())?.size ?? '';
    },
  });
  /** The photo of another colour covers the old one. A page that opens shows its photo at once. */
  protected readonly turned = linkedSignal({ source: this.product, computation: () => false });

  protected readonly ofColour = computed(
    () => this.page()?.choices.filter((c) => c.colour === this.chosen()?.name) ?? [],
  );
  /** What the price belongs to: the chosen size, or before that the first one that can be had. */
  protected readonly shown = computed(() => {
    const all = this.ofColour();
    return all.find((c) => c.size === this.picked()) ?? all.find((c) => !c.soldOut) ?? all[0];
  });
  protected readonly gone = computed(() =>
    Object.fromEntries((this.page()?.sizes ?? []).map((s) => [s, !this.ofColour().some((c) => c.size === s && !c.soldOut)])),
  );
  protected readonly left = computed(() =>
    !this.page()?.sizes.length || this.picked() ? this.shown()?.left : undefined,
  );
  protected readonly free = computed(() => isZero(this.shown()?.price.delivery ?? ''));
  /** What "Add to cart" puts in: the chosen kind, and where there are sizes only once a size is chosen. */
  protected readonly buying = computed(() => {
    const c = this.shown();
    return !c || c.soldOut || (this.page()?.sizes.length && !this.picked()) ? null : c;
  });
  /** Nothing of the chosen colour can be had. */
  protected readonly soldOut = computed(() => this.ofColour().every((c) => c.soldOut));
  /** The chosen kind is sold out, and where there are sizes a size is chosen: "Tell me when it is back" asks about it. */
  protected readonly missing = computed(() => {
    const c = this.shown();
    return !c?.soldOut || (this.page()?.sizes.length && !this.picked()) ? null : c;
  });
  protected readonly named = named;

  private readonly sizeGroup = viewChild<ElementRef<HTMLElement>>('sizeGroup');

  constructor() {
    effect(() => {
      const p = this.product();
      if (p) this.meta.updateTag({ name: 'description', content: p.summary });
    });
  }

  protected choose(colour: Colour): void {
    this.turned.set(true);
    this.chosen.set(colour);
    // the chosen size stays where the colour comes in it, also when it is sold out there
    this.pick(this.ofColour().some((c) => c.size === this.picked()) ? this.picked() : '');
  }

  /** The address keeps what is chosen, so a reload or a shared link shows the same. */
  protected pick(size: string): void {
    this.picked.set(size);
    const chosen = { colour: this.chosen()?.name ?? '', ...(size && { size }) };
    this.location.replaceState(
      this.location.path().split('?')[0],
      new URLSearchParams(chosen).toString(),
      this.location.getState(),
    );
  }

  /** "Add to cart" before a size is chosen: the sizes give a little shake, and the first that can be had takes the focus. */
  protected sizeFirst(): void {
    this.messages.say(this.words.t('Choose a size first.'));
    const group = this.sizeGroup()?.nativeElement;
    if (!group) return;
    group.querySelector<HTMLButtonElement>('button:not(.no)')?.focus();
    if (group.ownerDocument.defaultView?.matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    group.animate(
      [{ transform: 'none' }, { transform: 'translateX(-6px)' }, { transform: 'translateX(6px)' }, { transform: 'none' }],
      { duration: 300, easing: 'ease-in-out' },
    );
  }

  /** Where the person came from, exactly as they left it. */
  protected back(event: MouseEvent): void {
    if (!takes(event)) return;
    if (this.pages.hasPast()) this.location.back();
    else this.router.navigateByUrl('/');
  }

  protected async again(): Promise<void> {
    const slug = this.page()?.slug;
    if (!slug) return;
    try {
      const page = await this.shop.product(slug);
      const colour = this.chosen()?.name;
      this.page.set(page);
      this.chosen.set(page.colours.find((c) => c.name === colour) ?? page.colours[0]);
    } catch {
      this.messages.say(this.words.t('We cannot reach the shop. Check your connection and try again.'));
    }
  }

  private oneToday(onServer: boolean, carried: TransferState): string {
    const today = carried.get(TODAY, '') || new Date().toISOString().slice(0, 10);
    if (onServer) carried.set(TODAY, today);
    return today;
  }
}
