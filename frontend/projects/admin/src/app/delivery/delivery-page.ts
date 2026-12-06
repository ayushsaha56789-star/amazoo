import { afterNextRender, Component, computed, inject, Injector, signal } from '@angular/core';
import type { DeliveryAreaRow, DeliveryAreas, DeliveryAreaText, NewDeliveryArea, RegionsText } from 'ui';
import { Messages } from 'ui';

import { count } from '../catalogue/words';
import { Field, FormState } from '../core/forms';
import { Server, why } from '../core/server';
import { areaOf, days, readDays, readPin, readPlace, readPrefix, verdict } from './words';

const API = '/api/admin/delivery-areas';

/**
 * Where the shop delivers: the first digits of PIN codes, the place they are in, and the working days a parcel takes
 * there on top of the product's own. Only owners come here. A new shop delivers nowhere until one says where.
 */
@Component({
  selector: 'admin-delivery-page',
  imports: [Field],
  template: `
    <div class="in page">
      <h1 class="d">Where we deliver</h1>
      <p class="m intro">
        Shoppers can order to the PIN codes that start with the digits of an area. The longest start that fits counts:
        with 5 for South India and 560 for Bengaluru, 560001 is in Bengaluru. The first digit of a PIN code is its
        region: 1 and 2 the north, 3 and 4 the west, 5 and 6 the south, 7 and 8 the east.
      </p>

      @if (trouble(); as said) {
        <p class="err" role="alert">{{ said }}</p>
      } @else if (list(); as l) {
        @if (!l.areas.length) {
          <p class="panel note" id="nowhere">
            The shop delivers nowhere yet, so nobody can order. Press “Deliver to all of India” below, or add the places
            one by one.
          </p>
        }

        <h2 class="h" id="try-title">Try a PIN code</h2>
        <form class="form short" novalidate aria-labelledby="try-title" (submit)="tryPin($event)">
          <admin-field
            label="PIN code"
            name="pin"
            inputmode="numeric"
            [maxlength]="7"
            [error]="trying.at('pin')"
          />
          <div><button class="btn s">Check it</button></div>
        </form>
        <p class="answer" id="answer" role="status">{{ answer() }}</p>

        @if (l.missing.length) {
          <h2 class="h" id="all-title">All of India</h2>
          <div class="panel all">
            <p>
              {{ l.areas.length ? 'Adds the regions that are not in the list yet' : 'Adds the regions of India' }}, each
              with the working days a courier usually takes there:
            </p>
            <ul class="regions">
              @for (r of l.missing; track r.prefix) {
                <li>
                  <strong>{{ r.prefix }}</strong> {{ r.place }}, {{ days(r.extraDays) }}
                </li>
              }
            </ul>
            @if (l.areas.length) {
              <p class="m">The areas in the list stay as they are, and the longest start still counts.</p>
            }
            @if (askingAll()) {
              <p>{{ allQuestion(l) }}</p>
              <div class="row">
                <button class="btn p s" type="button" id="sure-all" [disabled]="busy()" (click)="addAll(l.missing)">
                  Yes, deliver there
                </button>
                <button class="btn s" type="button" (click)="notNow()">Not now</button>
              </div>
            } @else {
              <div><button class="btn" type="button" id="all" (click)="askAll()">Deliver to all of India</button></div>
            }
            @if (allProblem(); as said) {
              <p class="err" role="alert">{{ said }}</p>
            }
          </div>
        }

        <h2 class="h" id="add-title">Add an area</h2>
        <form class="form" novalidate aria-labelledby="add-title" (submit)="add($event)">
          <admin-field
            label="First digits of the PIN codes"
            name="prefix"
            inputmode="numeric"
            hint="1 to 6 digits, such as 560 for Bengaluru, or 5 for all of South India."
            [maxlength]="7"
            [error]="adding.at('prefix')"
          />
          <admin-field
            label="Place"
            name="place"
            hint="As shoppers know it, such as Bengaluru."
            [maxlength]="40"
            [error]="adding.at('place')"
          />
          <admin-field
            label="Extra working days"
            name="extraDays"
            inputmode="numeric"
            hint="On top of the days the product itself takes: 0 to 30."
            value="0"
            [maxlength]="2"
            [error]="adding.at('extraDays')"
          />
          @if (adding.general(); as said) {
            <p class="err" role="alert">{{ said }}</p>
          }
          <div><button class="btn p" [disabled]="adding.busy()">Add the area</button></div>
        </form>

        <h2 class="h" id="areas-title" tabindex="-1">The areas</h2>
        <ol class="rows" aria-labelledby="areas-title">
          @for (a of l.areas; track a.prefix) {
            <li class="panel" [id]="'area-' + a.prefix">
              @if (changing() === a.prefix) {
                <form
                  class="form"
                  novalidate
                  [attr.aria-label]="'Change the area ' + a.prefix"
                  (submit)="change($event, a)"
                >
                  <p>PIN codes that start with <strong>{{ a.prefix }}</strong></p>
                  <admin-field
                    label="Place"
                    name="place"
                    [value]="a.place"
                    [maxlength]="40"
                    [first]="true"
                    [error]="changingForm.at('place')"
                  />
                  <admin-field
                    label="Extra working days"
                    name="extraDays"
                    inputmode="numeric"
                    hint="0 to 30."
                    [value]="'' + a.extraDays"
                    [maxlength]="2"
                    [error]="changingForm.at('extraDays')"
                  />
                  @if (changingForm.general(); as said) {
                    <p class="err" role="alert">{{ said }}</p>
                  }
                  <div class="row">
                    <button class="btn p s" [disabled]="changingForm.busy()">Save the area</button>
                    <button class="btn s" type="button" (click)="stopChanging(a)">Cancel</button>
                  </div>
                </form>
              } @else if (removing() === a.prefix) {
                <p>
                  Remove the area <strong>{{ a.prefix }}</strong>, {{ a.place }}? {{ after(a, l.areas) }}
                </p>
                <div class="row">
                  <button class="btn p s" type="button" id="sure" [disabled]="busy()" (click)="remove(a)">
                    Yes, remove it
                  </button>
                  <button class="btn s" type="button" (click)="keep(a)">Keep it</button>
                </div>
              } @else {
                <p class="what">
                  <strong class="name">{{ a.place }}</strong>
                  <span class="m">{{ about(a) }}</span>
                </p>
                <div class="row">
                  <button
                    class="btn s"
                    type="button"
                    [id]="'change-' + a.prefix"
                    [attr.aria-label]="'Change the area ' + a.prefix"
                    (click)="startChanging(a)"
                  >
                    Change
                  </button>
                  <button
                    class="btn s"
                    type="button"
                    [id]="'remove-' + a.prefix"
                    [attr.aria-label]="'Remove the area ' + a.prefix"
                    (click)="startRemoving(a)"
                  >
                    Remove
                  </button>
                </div>
              }
              @if (problem()?.prefix === a.prefix) {
                <p class="err" role="alert">{{ problem()?.text }}</p>
              }
            </li>
          } @empty {
            <li class="m">There are no areas yet.</li>
          }
        </ol>
      } @else {
        <p class="m" role="status">Asking the server.</p>
      }
    </div>
  `,
  styles: `
    .intro,
    .note,
    .all,
    .form {
      max-width: 640px;
    }
    .short {
      max-width: 320px;
    }
    .answer {
      font-weight: 600;
    }
    .all {
      display: grid;
      gap: 8px;
    }
    .regions {
      display: grid;
      gap: 2px;
      margin: 0;
      padding-left: 20px;
    }
    .rows {
      display: grid;
      gap: 8px;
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
    }
    .name {
      font-weight: 600;
    }
  `,
})
export class DeliveryPage {
  private readonly server = inject(Server);
  private readonly messages = inject(Messages);
  private readonly injector = inject(Injector);

  protected readonly list = signal<DeliveryAreas | null>(null);
  protected readonly trouble = signal('');
  protected readonly busy = signal(false);
  /** The PIN code that was tried last: what it gets follows the list as it changes. */
  protected readonly tried = signal('');
  protected readonly answer = computed(() => {
    const pin = this.tried();
    return pin ? verdict(pin, this.list()?.areas ?? []) : '';
  });
  /** The area whose place and days are being changed, or nothing. */
  protected readonly changing = signal('');
  /** The area that asks whether it should really go, or nothing. */
  protected readonly removing = signal('');
  protected readonly askingAll = signal(false);
  /** What went wrong with the last change, at the area it was made to. */
  protected readonly problem = signal<{ prefix: string; text: string } | null>(null);
  protected readonly allProblem = signal('');
  protected readonly trying = new FormState();
  protected readonly adding = new FormState();
  protected readonly changingForm = new FormState();
  protected readonly days = days;

  constructor() {
    void this.load();
  }

  protected about(a: DeliveryAreaRow): string {
    return `PIN codes that start with ${a.prefix}, with ${days(a.extraDays)}`;
  }

  protected allQuestion(l: DeliveryAreas): string {
    const regions = count(l.missing.length, l.areas.length ? 'more region' : 'region');
    return `Deliver to ${regions}? Shoppers there can then order.`;
  }

  /** What becomes of the PIN codes of an area once it is gone: a shorter start may still fit them, a longer one stays. */
  protected after(a: DeliveryAreaRow, areas: readonly DeliveryAreaRow[]): string {
    const wider = areaOf(a.prefix.slice(0, -1), areas);
    const longer = areas.some((o) => o.prefix.length > a.prefix.length && o.prefix.startsWith(a.prefix));
    if (wider) {
      const then = `Its PIN codes then count as ${wider.place} (${wider.prefix}), with ${days(wider.extraDays)}.`;
      return longer ? `${then} The longer starts in the list stay as they are.` : then;
    }
    return longer
      ? 'Shoppers there can then not order any more, except where a longer start in the list fits.'
      : 'Shoppers there can then not order any more.';
  }

  protected async tryPin(event: Event): Promise<void> {
    await this.trying.send(event, async (v) => {
      this.tried.set('');
      this.tried.set(readPin(v.text('pin')));
    });
  }

  protected async add(event: Event): Promise<void> {
    const form = event.target as HTMLFormElement;
    let place = '';
    const done = await this.adding.send(event, async (v) => {
      // the same checks as the server's, to say a mistake at once: the server checks again
      const area: NewDeliveryArea = {
        prefix: readPrefix(v.text('prefix'), this.list()?.areas ?? []),
        place: readPlace(v.text('place')),
        extraDays: readDays(v.text('extraDays')),
      };
      place = area.place;
      this.list.set(await this.server.send<DeliveryAreas>('POST', API, area));
    });
    if (done) {
      form.reset();
      (form.elements.namedItem('extraDays') as HTMLInputElement).value = '0';
      this.messages.say(`Added the area “${place}”.`);
    }
  }

  protected askAll(): void {
    this.allProblem.set('');
    this.askingAll.set(true);
    this.focus('sure-all');
  }

  protected notNow(): void {
    this.askingAll.set(false);
    this.focus('all');
  }

  protected async addAll(missing: readonly DeliveryAreaRow[]): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.allProblem.set('');
    try {
      const text: RegionsText = { regions: missing.map((r) => r.prefix) };
      const list = await this.server.send<DeliveryAreas>('POST', `${API}/regions`, text);
      const added = missing.filter((r) => list.areas.some((a) => a.prefix === r.prefix)).length;
      this.list.set(list);
      this.askingAll.set(false);
      this.messages.say(added ? `Added ${count(added, 'region')} of India.` : 'Nothing was missing.');
      this.focus('areas-title');
    } catch (e) {
      this.allProblem.set(why(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected startChanging(a: DeliveryAreaRow): void {
    this.changingForm.clear();
    this.problem.set(null);
    this.removing.set('');
    this.changing.set(a.prefix);
  }

  protected stopChanging(a: DeliveryAreaRow): void {
    this.changing.set('');
    this.focus(`change-${a.prefix}`);
  }

  protected async change(event: Event, a: DeliveryAreaRow): Promise<void> {
    const done = await this.changingForm.send(event, async (v) => {
      const text: DeliveryAreaText = { place: readPlace(v.text('place')), extraDays: readDays(v.text('extraDays')) };
      this.list.set(await this.server.send<DeliveryAreas>('PUT', `${API}/${a.prefix}`, text));
    });
    if (done) {
      this.messages.say('The area is saved.');
      this.stopChanging(a);
    }
  }

  protected startRemoving(a: DeliveryAreaRow): void {
    this.problem.set(null);
    this.changing.set('');
    this.removing.set(a.prefix);
    this.focus('sure');
  }

  protected keep(a: DeliveryAreaRow): void {
    this.removing.set('');
    this.focus(`remove-${a.prefix}`);
  }

  protected async remove(a: DeliveryAreaRow): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.problem.set(null);
    try {
      this.list.set(await this.server.send<DeliveryAreas>('DELETE', `${API}/${a.prefix}`));
      this.messages.say(`Removed the area “${a.place}”.`);
      this.focus('areas-title');
    } catch (e) {
      this.problem.set({ prefix: a.prefix, text: why(e) });
      this.focus(`remove-${a.prefix}`);
    } finally {
      this.removing.set('');
      this.busy.set(false);
    }
  }

  private async load(): Promise<void> {
    try {
      this.list.set(await this.server.get<DeliveryAreas>(API));
    } catch (e) {
      this.trouble.set(why(e));
    }
  }

  private focus(id: string): void {
    afterNextRender({ write: () => document.getElementById(id)?.focus() }, { injector: this.injector });
  }
}
