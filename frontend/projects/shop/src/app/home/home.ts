import { Location } from '@angular/common';
import {
  afterNextRender,
  afterRenderEffect,
  Component,
  computed,
  ElementRef,
  inject,
  Injector,
  input,
  linkedSignal,
  signal,
} from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { calm, type Chip, Icon, Messages, type Option, type Reel, Sentence } from 'ui';

import type { How } from '../core/pages';
import { takes } from '../core/press';
import { type Goods, Shop } from '../core/shop';
import { Missing } from '../pages/missing';
import { address, asked, type Asked, isOn, less, narrowed, NOTHING, pick, say, searching, type Sort } from '../search/asked';
import { Box } from '../search/box';
import { Filters } from '../search/filters';
import { Wall } from '../wall/wall';
import { Deals } from './deals';
import { Departments } from './departments';
import { Strip } from './strip';
import { T, Tx, injectWords, w } from '../words/t';

/** Who looks at an answer this long has finished the sentence. */
const LOOKED = 3000;

const ORDER: Record<Sort, string> = {
  match: w('best match first'),
  price: w('lowest price first'),
  fast: w('fastest delivery first'),
  origin: w('by country of origin'),
};

/** "a, b and c", in the language spoken. */
const LISTS = { en: new Intl.ListFormat('en-IN'), hi: new Intl.ListFormat('hi-IN') };
const quoted = (words: string) => `“${words}”`;

/** The front page, the departments and the search. */
@Component({
  selector: 'shop-home',
  imports: [RouterLink, Icon, Box, Filters, Wall, Strip, Missing, Deals, Departments, T, Sentence, Tx],
  templateUrl: './home.html',
  styleUrl: './home.css',
})
export class Home {
  private readonly words = injectWords();

  readonly wall = input.required<Goods | null>();
  readonly asked = input.required<Asked>();
  readonly department = input<string>();
  readonly strip = input<Reel[]>([]);

  protected readonly shop = inject(Shop);
  private readonly router = inject(Router);
  private readonly location = inject(Location);
  private readonly messages = inject(Messages);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;

  protected readonly nothing = NOTHING;
  protected readonly departments = computed(() => this.shop.info()?.departments ?? []);
  protected readonly examples = computed(() => this.shop.info()?.examples ?? []);
  protected readonly place = computed(() => (this.department() ? `/c/${this.department()}` : '/'));
  /** The name of the department that is open, as a heading over its goods. */
  protected readonly departmentName = computed(
    () => this.departments().find((d) => d.slug === this.department())?.name ?? '',
  );
  protected readonly narrowed = computed(() => narrowed(this.asked()));
  protected readonly searched = computed(() => searching(this.asked()));
  protected readonly idle = computed(() => !this.searched() && !this.department());

  /** What is on the wall: the first page, and what "Show more" added. */
  protected readonly goods = linkedSignal(() => this.wall());
  protected readonly busy = signal(false);
  protected readonly entered = signal('');

  /** What is on its way to the wall. Every tap builds on it, so quick taps do not lose each other. */
  protected readonly wanted = computed(() => {
    const to = this.router.currentNavigation()?.extractedUrl;
    const here = to && this.router.serializeUrl(to).split('?')[0] === this.place();
    return here ? asked(to.queryParamMap) : this.asked();
  });
  /** The same words and filters, for another place. */
  protected readonly carried = computed(() => address(this.wanted()));

  protected readonly filters = computed(() =>
    (this.goods()?.filters ?? []).map((f) => ({
      ...f,
      options: f.options.map((o) => ({ ...o, on: isOn(o, this.asked(), this.wanted()) })),
    })),
  );
  /** The product opens in the colour that was found, and in the size if there was only one. */
  protected readonly chosen = computed(() => {
    const sizes = this.goods()?.chips.filter((c) => c.key.startsWith('size:')) ?? [];
    return this.searched() ? { size: sizes.length === 1 ? sizes[0].key.slice('size:'.length) : undefined } : null;
  });

  /** What was done with the words. When their meaning found the products, the words alone did not matter. */
  protected readonly notes = computed(() => {
    const { repairs = [], leftOut = [], total = 0, near = false, meaning = false } = this.goods() ?? {};
    if (meaning) return this.words.t('These come closest to what you mean.');
    const notes: string[] = [];
    const list = LISTS[this.words.language()];
    if (repairs.length) {
      const read = repairs.map((r) => this.words.t('{typed} as {used}', { typed: quoted(r.typed), used: quoted(r.used) }));
      notes.push(this.words.t('We read {read}.', { read: list.format(read) }));
    }
    if (leftOut.length) {
      const words = list.format(leftOut.map(quoted));
      notes.push(
        !total
          ? this.words.t('We did not understand {words}.', { words })
          : leftOut.length > 1
            ? this.words.t('We did not understand {words}, so they were left out.', { words })
            : this.words.t('We did not understand {words}, so it was left out.', { words }),
      );
    }
    if (near) notes.push(this.words.t('Nothing matches all of that. These come closest.'));
    return notes.join(' ');
  });
  protected readonly count = computed(() => {
    const { total = 0, near = false } = this.goods() ?? {};
    if (this.idle()) return this.words.t('Prices include tax and delivery.');
    if (!total || near) return '';
    if (total === 1) return this.words.t('1 product.');
    return this.searched()
      ? this.words.t('{total} products, {order}.', { total, order: ORDER[this.asked().sort] })
      : this.words.t('{total} products.', { total });
  });

  constructor() {
    afterRenderEffect((cleanUp) => {
      const { q } = this.asked();
      const goods = this.goods();
      if (!q || !goods || (goods.total && !goods.near && !goods.leftOut.length && !goods.meaning)) return;
      const timer = setTimeout(() => this.shop.missed(q), this.entered() === q ? 0 : LOOKED);
      cleanUp(() => clearTimeout(timer));
    });
  }

  protected ask(q: string): void {
    const now = this.wanted();
    if (q !== now.q) this.go(say(now, q));
  }

  /** The sentence is finished. On a phone the box goes up, so the answer is on the screen. */
  protected finish(q: string): void {
    this.entered.set(q);
    if (!matchMedia('(max-width: 640px)').matches) return;
    this.host.querySelector('shop-box')?.scrollIntoView({ behavior: calm() ? 'instant' : 'smooth' });
  }

  protected without(chip: Chip): Asked {
    return less(this.wanted(), chip);
  }

  protected example(q: string): Asked {
    return say(this.wanted(), q);
  }

  protected spelling(): Asked {
    return { ...this.wanted(), exact: true };
  }

  protected pick(option: Option): void {
    this.go(pick(this.wanted(), option));
  }

  protected clear(): void {
    const on = this.filters().flatMap((f) => f.options.filter((o) => o.on));
    this.go({ ...on.reduce<Asked>(pick, this.wanted()), sort: 'match' });
  }

  /**
   * A department that the keyboard reached comes wholly into sight: the browser leaves one that is half seen at the
   * end of the sliding row where it is, half under the words next to it.
   */
  protected reveal(event: FocusEvent): void {
    if (event.target instanceof HTMLElement) event.target.scrollIntoView({ block: 'nearest', inline: 'nearest' });
  }

  protected order(sort: Sort): void {
    this.go({ ...this.wanted(), sort });
  }

  protected href(next: Asked): string {
    return this.router.serializeUrl(this.router.createUrlTree([this.place()], { queryParams: address(next) }));
  }

  /**
   * A tap on a link of this page, with the search it leads to, and the example it is, if it is one. With a key held
   * down it is the browser's, which opens the link in a new tab or window. It gives back nothing on purpose: when a
   * handler in a template gives back false, Angular cancels the tap, and then that tab would never open.
   */
  protected tap(event: MouseEvent, next: Asked, example?: string): void {
    if (!takes(event)) return;
    this.go(next);
    if (example !== undefined) this.finish(example);
  }

  /** Other goods on this page. Only the first step of a search is a step back, so "Back" does not go letter by letter. */
  protected go(next: Asked): void {
    const { began = false } = (this.location.getState() as { began?: boolean } | null) ?? {};
    const before = this.searched();
    const after = searching(next);
    if (before && !after && began) {
      this.location.back();
      return;
    }
    this.router
      .navigate([this.place()], {
        queryParams: address(next),
        replaceUrl: before || !after,
        state: { began: after && (began || !before) },
        info: 'stay' satisfies How,
      })
      .catch(() => undefined);
  }

  protected async more(): Promise<void> {
    const shown = this.goods();
    if (!shown || this.busy()) return;
    const pages = shown.pages + 1;
    this.busy.set(true);
    try {
      const goods = await this.shop.wall(this.asked(), this.department(), pages);
      if (this.goods() !== shown) return;
      this.goods.set(goods);
      // whoever comes back finds all of them again
      this.location.replaceState(this.location.path(), '', { ...(this.location.getState() as object), pages });
      const first = () => this.host.querySelectorAll<HTMLElement>('shop-card a')[shown.cards.length];
      afterNextRender({ read: () => first()?.focus({ preventScroll: true }) }, { injector: this.injector });
    } catch {
      this.messages.say(this.words.t('We cannot reach the shop. Check your connection and try again.'));
    } finally {
      this.busy.set(false);
    }
  }
}
