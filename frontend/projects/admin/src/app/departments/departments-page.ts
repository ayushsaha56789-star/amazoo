import { afterNextRender, Component, computed, inject, Injector, signal } from '@angular/core';
import type { DepartmentRow } from 'ui';
import { Messages } from 'ui';

import { count } from '../catalogue/words';
import { Field, FormState } from '../core/forms';
import { Server, why } from '../core/server';
import { Staff } from '../core/staff';

const API = '/api/admin/departments';

/** The departments in the order the shop shows them. Who works on products adds, renames, moves and removes them. */
@Component({
  selector: 'admin-departments-page',
  imports: [Field],
  template: `
    <div class="in page">
      <h1 class="d">Departments</h1>
      <p class="m intro">
        The shop shows its departments in this order. Only a department without products can be removed: move its
        products to another department first.
      </p>

      @if (mayChange()) {
        <form class="form" novalidate (submit)="add($event)">
          <admin-field label="A new department" name="name" [maxlength]="60" [error]="adding.at('name')" />
          @if (adding.general(); as said) {
            <p class="err" role="alert">{{ said }}</p>
          }
          <div><button class="btn p" [disabled]="adding.busy()">Add the department</button></div>
        </form>
      }

      @if (trouble(); as said) {
        <p class="err" role="alert">{{ said }}</p>
      } @else if (rows(); as all) {
        <ol class="rows" aria-label="The departments, in their order">
          @for (d of all; track d.id; let first = $first, last = $last) {
            <li class="panel">
              @if (renaming() === d.id) {
                <form class="form" novalidate (submit)="rename($event, d)">
                  <admin-field
                    label="New name"
                    name="name"
                    [value]="d.name"
                    [maxlength]="60"
                    [first]="true"
                    [error]="renamingForm.at('name')"
                  />
                  @if (renamingForm.general(); as said) {
                    <p class="err" role="alert">{{ said }}</p>
                  }
                  <div class="row">
                    <button class="btn p s" [disabled]="renamingForm.busy()">Save the name</button>
                    <button class="btn s" type="button" (click)="stopRenaming(d)">Cancel</button>
                  </div>
                </form>
              } @else if (removing() === d.id) {
                <p>Remove <strong>{{ d.name }}</strong> from the shop?</p>
                <div class="row">
                  <button class="btn p s" type="button" id="sure" [disabled]="busy()" (click)="remove(d)">
                    Yes, remove it
                  </button>
                  <button class="btn s" type="button" (click)="keep(d)">Keep it</button>
                </div>
              } @else {
                <p class="what">
                  <strong class="name">{{ d.name }}</strong>
                  <span class="m">{{ about(d) }}</span>
                </p>
                @if (mayChange()) {
                  <div class="row">
                    <button
                      class="btn s"
                      type="button"
                      [id]="'up-' + d.id"
                      [disabled]="first || busy()"
                      [attr.aria-label]="'Move ' + d.name + ' up'"
                      (click)="move(d, -1)"
                    >
                      Up
                    </button>
                    <button
                      class="btn s"
                      type="button"
                      [id]="'down-' + d.id"
                      [disabled]="last || busy()"
                      [attr.aria-label]="'Move ' + d.name + ' down'"
                      (click)="move(d, 1)"
                    >
                      Down
                    </button>
                    <button
                      class="btn s"
                      type="button"
                      [id]="'rename-' + d.id"
                      [attr.aria-label]="'Rename ' + d.name"
                      (click)="startRenaming(d)"
                    >
                      Rename
                    </button>
                    @if (d.products === 0) {
                      <button
                        class="btn s"
                        type="button"
                        [id]="'remove-' + d.id"
                        [attr.aria-label]="'Remove ' + d.name"
                        (click)="startRemoving(d)"
                      >
                        Remove
                      </button>
                    }
                  </div>
                }
              }
              @if (problem()?.id === d.id) {
                <p class="err" role="alert">{{ problem()?.text }}</p>
              }
            </li>
          } @empty {
            <li class="m">There are no departments yet.</li>
          }
        </ol>
      } @else {
        <p class="m" role="status">Asking the server.</p>
      }
    </div>
  `,
  styles: `
    .intro {
      max-width: 60ch;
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
export class DepartmentsPage {
  private readonly server = inject(Server);
  private readonly staff = inject(Staff);
  private readonly messages = inject(Messages);
  private readonly injector = inject(Injector);

  protected readonly mayChange = computed(() => this.staff.may('PRODUCTS'));
  protected readonly rows = signal<DepartmentRow[] | null>(null);
  protected readonly trouble = signal('');
  protected readonly busy = signal(false);
  /** The department whose name is being changed, or 0. */
  protected readonly renaming = signal(0);
  /** The department that asks whether it should really go, or 0. */
  protected readonly removing = signal(0);
  /** What went wrong with the last change, at the department it was made to. */
  protected readonly problem = signal<{ id: number; text: string } | null>(null);
  protected readonly adding = new FormState();
  protected readonly renamingForm = new FormState();

  constructor() {
    void this.load();
  }

  protected about(d: DepartmentRow): string {
    if (!d.products) return 'No products';
    return `${count(d.products, 'product')}, ${d.live.toLocaleString('en-IN')} of them on sale`;
  }

  protected async add(event: Event): Promise<void> {
    const form = event.target as HTMLFormElement;
    let name = '';
    const done = await this.adding.send(event, async (v) => {
      name = v.text('name');
      this.rows.set(await this.server.send<DepartmentRow[]>('POST', API, { name }));
    });
    if (done) {
      form.reset();
      this.messages.say(`Added the department “${name.replace(/\s+/g, ' ')}”.`);
    }
  }

  protected startRenaming(d: DepartmentRow): void {
    this.renamingForm.clear();
    this.problem.set(null);
    this.removing.set(0);
    this.renaming.set(d.id);
  }

  protected stopRenaming(d: DepartmentRow): void {
    this.renaming.set(0);
    this.focus(`rename-${d.id}`);
  }

  protected async rename(event: Event, d: DepartmentRow): Promise<void> {
    const done = await this.renamingForm.send(event, async (v) => {
      this.rows.set(await this.server.send<DepartmentRow[]>('PUT', `${API}/${d.id}`, { name: v.text('name') }));
    });
    if (done) {
      this.messages.say('The new name is saved.');
      this.stopRenaming(d);
    }
  }

  protected startRemoving(d: DepartmentRow): void {
    this.problem.set(null);
    this.renaming.set(0);
    this.removing.set(d.id);
    this.focus('sure');
  }

  protected keep(d: DepartmentRow): void {
    this.removing.set(0);
    this.focus(`remove-${d.id}`);
  }

  protected async remove(d: DepartmentRow): Promise<void> {
    if (await this.change(d, () => this.server.send<DepartmentRow[]>('DELETE', `${API}/${d.id}`))) {
      this.messages.say(`Removed the department “${d.name}”.`);
      this.focus('main');
    }
    this.removing.set(0);
  }

  protected async move(d: DepartmentRow, by: -1 | 1): Promise<void> {
    const ids = (this.rows() ?? []).map((r) => r.id);
    const at = ids.indexOf(d.id);
    ids.splice(at, 1);
    ids.splice(at + by, 0, d.id);
    if (await this.change(d, () => this.server.send<DepartmentRow[]>('PUT', API, { ids }))) {
      this.messages.say(`Moved “${d.name}” ${by < 0 ? 'up' : 'down'}.`);
      // the button stays under the finger, unless the department has reached the end
      const same = `${by < 0 ? 'up' : 'down'}-${d.id}`;
      const other = `${by < 0 ? 'down' : 'up'}-${d.id}`;
      afterNextRender(
        {
          write: () => {
            const button = document.getElementById(same) as HTMLButtonElement | null;
            (button && !button.disabled ? button : document.getElementById(other))?.focus();
          },
        },
        { injector: this.injector },
      );
    }
  }

  private async change(d: DepartmentRow, work: () => Promise<DepartmentRow[]>): Promise<boolean> {
    if (this.busy()) return false;
    this.busy.set(true);
    this.problem.set(null);
    try {
      this.rows.set(await work());
      return true;
    } catch (e) {
      this.problem.set({ id: d.id, text: why(e) });
      return false;
    } finally {
      this.busy.set(false);
    }
  }

  private async load(): Promise<void> {
    try {
      this.rows.set(await this.server.get<DepartmentRow[]>(API));
    } catch (e) {
      this.trouble.set(why(e));
    }
  }

  private focus(id: string): void {
    afterNextRender(
      { write: () => (id === 'main' ? document.querySelector('main') : document.getElementById(id))?.focus() },
      { injector: this.injector },
    );
  }
}
