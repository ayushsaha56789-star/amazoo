import { Component, computed, input } from '@angular/core';
import { type PricePoint, Rupees, rupees } from 'ui';

import { T, injectWords } from '../words/t';

const DAY = 86_400_000;

/** The price of the last 30 days as steps. The points only place the line; every price shown is the text of the server. */
@Component({
  selector: 'shop-chart',
  imports: [Rupees, T],
  template: `
    @let l = line();
    @if (l) {
      <div class="plot" role="img" [attr.aria-label]="l.says">
        <svg viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true">
          <path [attr.d]="l.path" />
        </svg>
        <i [style.top.%]="l.y"></i>
        <b [style.top.%]="l.y">{{ l.now | rupees }}</b>
        @if (l.top; as t) {
          <span [style.left.%]="t.x">{{ t.amount | rupees }}</span>
        }
      </div>
      <p class="axis"><span>{{ '30 days ago' | t }}</span><span>{{ 'Today' | t }}</span></p>
    }
  `,
  styles: `
    :host {
      display: block;
    }
    .plot {
      position: relative;
      height: 64px;
      margin: 28px 72px 8px 0;
    }
    svg {
      position: absolute;
      inset: 0;
      width: 100%;
      height: 100%;
      overflow: visible;
    }
    path {
      fill: none;
      stroke: var(--acc);
      stroke-width: 2.5;
      vector-effect: non-scaling-stroke;
    }
    i {
      position: absolute;
      right: -5px;
      width: 10px;
      height: 10px;
      margin-top: -5px;
      border-radius: 50%;
      background: var(--acc);
      box-shadow: 0 0 0 4px color-mix(in oklab, var(--acc) 22%, transparent);
    }
    b {
      position: absolute;
      left: calc(100% + 12px);
      font-size: 14px;
      line-height: 20px;
      margin-top: -10px;
      font-weight: 700;
    }
    .plot span {
      position: absolute;
      top: -24px;
      padding-left: 2px;
      font-size: 13px;
      line-height: 18px;
    }
    .axis {
      display: flex;
      justify-content: space-between;
      margin-right: 72px;
      font-size: 13px;
      line-height: 18px;
    }
  `,
})
export class Chart {
  private readonly words = injectWords();

  readonly history = input.required<PricePoint[]>();
  /** The day the page was made, so that server and browser draw the same line. */
  readonly today = input.required<string>();

  protected readonly line = computed(() => {
    const points = this.history();
    if (!points.length) return null;
    const end = Date.parse(this.today());
    const at = (day: string) => Math.max(0, Math.min(100, 100 - ((end - Date.parse(day)) / DAY / 30) * 100));
    const steps = points.map((p) => ({ x: at(p.from), amount: p.amount, size: Number(p.amount) }));
    const sizes = steps.map((s) => s.size);
    const low = Math.min(...sizes);
    const high = Math.max(...sizes);
    const y = (size: number) => (high === low ? 50 : ((high - size) / (high - low)) * 100);
    const now = steps[steps.length - 1];
    const path = steps.map((s, i) => `${i ? 'H' : 'M'}${s.x.toFixed(2)}${i ? 'V' : ' '}${y(s.size).toFixed(2)}`).join('');
    const top = steps.find((s) => s.size === high);
    const bottom = steps.find((s) => s.size === low);
    return {
      path: `${path}H100`,
      y: y(now.size),
      now: now.amount,
      top: high === low ? null : top,
      says:
        high === low
          ? this.words.t('The price was {amount} all the time', { amount: rupees(now.amount) })
          : this.words.t('Lowest {amount}, highest {amount2}, today {amount3}', { amount: rupees(bottom!.amount), amount2: rupees(top!.amount), amount3: rupees(now.amount) }),
    };
  });
}
