import { Location } from '@angular/common';
import { Component, computed, effect, inject, input, linkedSignal, makeStateKey, TransferState } from '@angular/core';
import { Meta } from '@angular/platform-browser';
import { Router, RouterLink } from '@angular/router';
import { type Colour, Icon, isZero, Messages, type ProductPage, Rupees } from 'ui';

import { API_BASE } from '../core/api';
import { Pages } from '../core/pages';
import { takes } from '../core/press';
import { Shop } from '../core/shop';
import { Missing } from '../pages/missing';
import { Chart } from './chart';
import { Gallery } from './gallery';
import { PinBox } from './pin-box';

const TODAY = makeStateKey<string>('today');

@Component({
  selector: 'shop-product',
  imports: [RouterLink, Icon, Rupees, Missing, Chart, Gallery, PinBox],
  templateUrl: './product.html',
  styleUrl: './product.css',
})
export class Product {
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
      return ofColour?.find((c) => c.size === this.size() && !c.soldOut)?.size ?? '';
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

  constructor() {
    effect(() => {
      const p = this.product();
      if (p) this.meta.updateTag({ name: 'description', content: p.summary });
    });
  }

  protected choose(colour: Colour): void {
    this.turned.set(true);
    this.chosen.set(colour);
    this.pick(this.gone()[this.picked()] ? '' : this.picked());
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
      this.messages.say('We cannot reach the shop. Check your connection and try again.');
    }
  }

  private oneToday(onServer: boolean, carried: TransferState): string {
    const today = carried.get(TODAY, '') || new Date().toISOString().slice(0, 10);
    if (onServer) carried.set(TODAY, today);
    return today;
  }
}
