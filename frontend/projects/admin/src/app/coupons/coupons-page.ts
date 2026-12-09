import { afterNextRender, Component, computed, inject, Injector, signal } from '@angular/core';
import type { CouponForm, CouponList, CouponRow } from 'ui';
import { Messages } from 'ui';

import { Cell } from '../catalogue/fields';
import { count } from '../catalogue/words';
import { FormState } from '../core/forms';
import { Server, why } from '../core/server';
import { Staff } from '../core/staff';
import { when } from '../core/time';
import { readCode, readOff, readPercent, readUses } from './words';

const API = '/api/admin/coupons';

/**
 * Coupons: a code that shoppers type in their cart or at the checkout, which takes a percent or an amount off the
 * things of an order. Everybody signed in sees them; who may change prices makes and stops them. A coupon is never
 * changed or deleted, only stopped, so that a code always means one discount.
 */
@Component({
  selector: 'admin-coupons-page',
  imports: [Cell],
  template: `
    <div class="in page">
      <h1 class="d">Coupons</h1>
      <p class="m intro">
        Shoppers type the code of a coupon in their cart or at the checkout. It takes a percent or an amount off the
        things of the order, never the delivery, and at most half of the things. It takes off whole rupees, rounded down:
        10% of ₹1,299 is ₹129. A coupon is never changed or deleted, only stopped: one code is one discount, for ever.
      </p>

      @if (trouble(); as said) {
        <p class="err" role="alert">{{ said }}</p>
      } @else if (list(); as l) {
        @if (mayPrice()) {
          <h2 class="h" id="make-title">Make a coupon</h2>
          <form class="form" novalidate aria-labelledby="make-title" (submit)="make($event)">
            <admin-cell
              label="Code"
              name="code"
              [plain]="true"
              [maxlength]="24"
              hint="4 to 20 capital letters and digits, such as DIWALI10."
              [error]="making.at('code')"
            />
            <fieldset>
              <legend class="l">It takes off</legend>
              <label class="tick">
                <input
                  type="radio"
                  name="kind"
                  value="percent"
                  [checked]="kind() === 'percent'"
                  (change)="kind.set('percent')"
                />
                <span>A percent of the things</span>
              </label>
              <label class="tick">
                <input type="radio" name="kind" value="flat" [checked]="kind() === 'flat'" (change)="kind.set('flat')" />
                <span>An amount</span>
              </label>
            </fieldset>
            @if (kind() === 'percent') {
              <admin-cell
                label="Percent off"
                name="percent"
                inputmode="numeric"
                [maxlength]="3"
                hint="A whole number from 1 to 50."
                [error]="making.at('percent')"
              />
              <admin-cell
                label="Up to, in rupees"
                name="most"
                inputmode="numeric"
                [maxlength]="12"
                hint="The most it takes off an order. Leave it empty for no limit."
                [error]="making.at('most')"
              />
            } @else {
              <admin-cell
                label="Amount off, in rupees"
                name="flat"
                inputmode="numeric"
                [maxlength]="12"
                [error]="making.at('flat')"
              />
            }
            <admin-cell
              label="The things cost at least, in rupees"
              name="minItems"
              inputmode="numeric"
              [maxlength]="12"
              hint="Without the delivery. Leave it empty for any amount. With an amount off, at least twice that amount."
              [error]="making.at('minItems')"
            />
            <div class="field">
              <label class="l" for="coupon-starts">First day</label>
              <input
                id="coupon-starts"
                class="field-in day"
                name="startsOn"
                type="date"
                [min]="l.today"
                [attr.aria-invalid]="making.at('startsOn') ? true : null"
                [attr.aria-describedby]="making.at('startsOn') ? 'coupon-starts-hint coupon-starts-error' : 'coupon-starts-hint'"
              />
              <p class="hint" id="coupon-starts-hint">Leave it empty to start today.</p>
              @if (making.at('startsOn'); as said) {
                <p class="err" id="coupon-starts-error">{{ said }}</p>
              }
            </div>
            <div class="field">
              <label class="l" for="coupon-ends">Last day</label>
              <input
                id="coupon-ends"
                class="field-in day"
                name="endsOn"
                type="date"
                [min]="l.today"
                [attr.aria-invalid]="making.at('endsOn') ? true : null"
                [attr.aria-describedby]="making.at('endsOn') ? 'coupon-ends-hint coupon-ends-error' : 'coupon-ends-hint'"
              />
              <p class="hint" id="coupon-ends-hint">It works until the end of that day. Leave it empty to stop it yourself.</p>
              @if (making.at('endsOn'); as said) {
                <p class="err" id="coupon-ends-error">{{ said }}</p>
              }
            </div>
            <admin-cell
              label="Orders in all"
              name="uses"
              inputmode="numeric"
              [maxlength]="9"
              hint="How many orders may use it. Leave it empty for no limit."
              [error]="making.at('uses')"
            />
            <label class="tick">
              <input type="checkbox" name="once" value="yes" />
              <span>One order for each mobile number</span>
            </label>
            @if (making.general(); as said) {
              <p class="err" role="alert">{{ said }}</p>
            }
            <div><button class="btn p" [disabled]="making.busy()">Make the coupon</button></div>
          </form>
        } @else {
          <p class="panel note">Only who may change prices makes and stops coupons.</p>
        }

        <h2 class="h" id="coupons-title" tabindex="-1">The coupons</h2>
        <ol class="rows" aria-labelledby="coupons-title">
          @for (c of l.coupons; track c.id) {
            <li class="panel" [id]="'coupon-' + c.id">
              @if (stopping() === c.id) {
                <p>
                  Stop the coupon <strong class="code">{{ c.code }}</strong>? It takes nothing off from now on, also in
                  the carts that have it. The orders that had it keep what it took.
                </p>
                <div class="row">
                  <button class="btn p s" type="button" id="sure" [disabled]="busy()" (click)="stop(c)">
                    Yes, stop it
                  </button>
                  <button class="btn s" type="button" (click)="keep(c)">Keep it</button>
                </div>
              } @else {
                <div class="what">
                  <p>
                    <strong class="code">{{ c.code }}</strong>
                    <span class="state" [class.on]="c.on">{{ c.state }}</span>
                  </p>
                  <p>{{ c.rules }}</p>
                  <p class="m small">{{ used(c) }} · Made {{ when(c.madeAt) }}</p>
                </div>
                @if (mayPrice() && c.stoppable) {
                  <button
                    class="btn s"
                    type="button"
                    [id]="'stop-' + c.id"
                    [attr.aria-label]="'Stop the coupon ' + c.code"
                    (click)="startStopping(c)"
                  >
                    Stop
                  </button>
                }
              }
              @if (problem()?.id === c.id) {
                <p class="err wide" role="alert">{{ problem()?.text }}</p>
              }
            </li>
          } @empty {
            <li class="m">There are no coupons yet.</li>
          }
        </ol>
      } @else {
        <p class="m" role="status">Asking the server.</p>
      }
    </div>
  `,
  styles: `
    .intro,
    .note {
      max-width: 640px;
    }
    .day {
      width: min(100%, 220px);
    }
    .rows {
      display: grid;
      gap: 8px;
      max-width: 820px;
      padding: 0;
      list-style: none;
    }
    .rows > li {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 8px 16px;
    }
    .what {
      display: grid;
      gap: 2px;
      min-width: 0;
    }
    .what p {
      margin: 0;
      overflow-wrap: anywhere;
    }
    .code {
      font-weight: 700;
      letter-spacing: 0.04em;
    }
    .state {
      display: inline-block;
      margin-left: 8px;
      padding: 0 8px;
      border: 1px solid var(--line);
      border-radius: var(--round);
      font-size: 13px;
      line-height: 22px;
      font-weight: 500;
      color: var(--mut);
    }
    .state.on {
      border-color: transparent;
      background: var(--tint);
      color: inherit;
    }
    .small {
      font-size: 14px;
      line-height: 20px;
    }
    .wide {
      flex-basis: 100%;
    }
  `,
})
export class CouponsPage {
  private readonly server = inject(Server);
  private readonly messages = inject(Messages);
  private readonly injector = inject(Injector);
  private readonly staff = inject(Staff);

  protected readonly list = signal<CouponList | null>(null);
  protected readonly trouble = signal('');
  protected readonly busy = signal(false);
  protected readonly kind = signal<'percent' | 'flat'>('percent');
  /** The coupon that asks whether it should really stop, or nothing. */
  protected readonly stopping = signal<number | null>(null);
  /** What went wrong with the last stop, at the coupon it was for. */
  protected readonly problem = signal<{ id: number; text: string } | null>(null);
  protected readonly making = new FormState();
  protected readonly mayPrice = computed(() => this.staff.may('PRICES'));
  protected readonly when = when;

  constructor() {
    void this.load();
  }

  protected used(c: CouponRow): string {
    return c.uses == null
      ? `Used in ${count(c.used, 'order')}`
      : `Used in ${c.used.toLocaleString('en-IN')} of ${count(c.uses, 'order')}`;
  }

  protected async make(event: Event): Promise<void> {
    const form = event.target as HTMLFormElement;
    let code = '';
    const done = await this.making.send(event, async (v) => {
      // the same checks as the server's, to say a mistake at once: the server checks again
      const percent = this.kind() === 'percent';
      const coupon: CouponForm = {
        code: readCode(v.text('code')),
        percent: percent ? readPercent(v.text('percent')) : undefined,
        most: percent ? readOff('most', v.text('most'), false) : undefined,
        flat: percent ? undefined : readOff('flat', v.text('flat'), true),
        minItems: readOff('minItems', v.text('minItems'), false, true),
        startsOn: v.text('startsOn') || undefined,
        endsOn: v.text('endsOn') || undefined,
        uses: readUses(v.text('uses')),
        once: v.all('once').length > 0,
      };
      code = coupon.code ?? '';
      this.list.set(await this.server.send<CouponList>('POST', API, coupon));
    });
    if (done) {
      form.reset();
      this.kind.set('percent');
      this.messages.say(`Made the coupon “${code}”. Shoppers can use it from its first day.`);
    }
  }

  protected startStopping(c: CouponRow): void {
    this.problem.set(null);
    this.stopping.set(c.id);
    this.focus('sure');
  }

  protected keep(c: CouponRow): void {
    this.stopping.set(null);
    this.focus(`stop-${c.id}`);
  }

  protected async stop(c: CouponRow): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.problem.set(null);
    try {
      this.list.set(await this.server.send<CouponList>('POST', `${API}/${c.id}/stop`));
      this.messages.say(`Stopped the coupon “${c.code}”.`);
      this.focus('coupons-title');
    } catch (e) {
      this.problem.set({ id: c.id, text: why(e) });
      this.focus(`stop-${c.id}`);
    } finally {
      this.stopping.set(null);
      this.busy.set(false);
    }
  }

  private async load(): Promise<void> {
    try {
      this.list.set(await this.server.get<CouponList>(API));
    } catch (e) {
      this.trouble.set(why(e));
    }
  }

  private focus(id: string): void {
    afterNextRender({ write: () => document.getElementById(id)?.focus() }, { injector: this.injector });
  }
}
