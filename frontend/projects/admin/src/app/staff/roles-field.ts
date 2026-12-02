import { Component, input } from '@angular/core';
import type { RoleInfo } from 'ui';

let made = 0;

/** The kinds of work as boxes to tick, each with what it allows. The form reads them by the name "roles". */
@Component({
  selector: 'admin-roles-field',
  template: `
    <fieldset [attr.aria-describedby]="error() ? id + '-error' : null">
      <legend>{{ legend() }}</legend>
      @for (r of roles(); track r.role) {
        <label class="tick">
          <input
            type="checkbox"
            name="roles"
            [value]="r.role"
            [checked]="chosen().includes(r.role)"
            [attr.aria-invalid]="error() ? true : null"
            [attr.aria-describedby]="error() ? id + '-error' : null"
          />
          <span class="what">
            <span class="name">{{ r.name }}</span>
            <span class="hint">{{ r.about }}</span>
          </span>
        </label>
      }
      @if (error()) {
        <p class="err" [id]="id + '-error'">{{ error() }}</p>
      }
    </fieldset>
  `,
  styles: `
    .what {
      display: grid;
      gap: 2px;
    }
    .name {
      font-weight: 600;
    }
  `,
})
export class RolesField {
  readonly roles = input.required<readonly RoleInfo[]>();
  readonly chosen = input<readonly string[]>([]);
  readonly error = input('');
  readonly legend = input('Works on');

  protected readonly id = `roles-${++made}`;
}
