import { afterNextRender, Component, computed, input } from '@angular/core';

let made = 0;

/** A label, a box for several lines of text, a hint and what is wrong with it. Looks like the one-line field. */
@Component({
  selector: 'admin-area',
  template: `
    <label class="l" [for]="id">{{ label() }}</label>
    <textarea
      class="field-in area"
      [id]="id"
      [name]="name()"
      [rows]="rows()"
      [value]="value()"
      [attr.maxlength]="maxlength()"
      [attr.aria-invalid]="error() ? true : null"
      [attr.aria-describedby]="described()"
    ></textarea>
    @if (hint()) {
      <p class="hint" [id]="id + '-hint'">{{ hint() }}</p>
    }
    @if (error()) {
      <p class="err" [id]="id + '-error'">{{ error() }}</p>
    }
  `,
  styles: `
    .area {
      height: auto;
      min-height: 96px;
      padding: 10px 12px;
      line-height: 24px;
      resize: vertical;
    }
  `,
  host: { class: 'field' },
})
export class Area {
  readonly label = input.required<string>();
  readonly name = input.required<string>();
  readonly value = input('');
  readonly rows = input(4);
  readonly maxlength = input<number | null>(null);
  readonly hint = input('');
  readonly error = input('');

  protected readonly id = `area-${++made}`;
  protected readonly described = computed(
    () => [this.error() && `${this.id}-error`, this.hint() && `${this.id}-hint`].filter(Boolean).join(' ') || null,
  );
}

export interface Option {
  value: string;
  label: string;
}

/** A label, a list to choose from, a hint and what is wrong with it. */
@Component({
  selector: 'admin-choice',
  template: `
    <label class="l" [for]="id">{{ label() }}</label>
    <select
      class="field-in"
      [id]="id"
      [name]="name()"
      [attr.aria-invalid]="error() ? true : null"
      [attr.aria-describedby]="described()"
    >
      @for (o of options(); track o.value) {
        <option [value]="o.value" [selected]="o.value === value()">{{ o.label }}</option>
      }
    </select>
    @if (hint()) {
      <p class="hint" [id]="id + '-hint'">{{ hint() }}</p>
    }
    @if (error()) {
      <p class="err" [id]="id + '-error'">{{ error() }}</p>
    }
  `,
  host: { class: 'field' },
})
export class Choice {
  readonly label = input.required<string>();
  readonly name = input.required<string>();
  readonly options = input.required<readonly Option[]>();
  readonly value = input('');
  readonly hint = input('');
  readonly error = input('');

  protected readonly id = `choice-${++made}`;
  protected readonly described = computed(
    () => [this.error() && `${this.id}-error`, this.hint() && `${this.id}-hint`].filter(Boolean).join(' ') || null,
  );
}

/**
 * A one-line field like admin-field, for the lines of a list the page keeps itself: it may take amounts with paise, and
 * what is typed bubbles up as an "input" event of the element.
 */
@Component({
  selector: 'admin-cell',
  template: `
    <label class="l" [for]="id">{{ label() }}</label>
    <input
      class="field-in"
      [id]="id"
      [name]="name()"
      [value]="value()"
      autocomplete="off"
      [attr.inputmode]="inputmode()"
      [attr.maxlength]="maxlength()"
      [attr.spellcheck]="plain() ? false : null"
      [attr.autocapitalize]="plain() ? 'characters' : null"
      [attr.aria-invalid]="error() ? true : null"
      [attr.aria-describedby]="described()"
    />
    @if (hint()) {
      <p class="hint" [id]="id + '-hint'">{{ hint() }}</p>
    }
    @if (error()) {
      <p class="err" [id]="id + '-error'">{{ error() }}</p>
    }
  `,
  host: { class: 'field' },
})
export class Cell {
  readonly label = input.required<string>();
  readonly name = input.required<string>();
  readonly value = input('');
  readonly inputmode = input<'text' | 'numeric' | 'decimal' | null>(null);
  readonly maxlength = input<number | null>(null);
  /** Codes such as an SKU: no spelling help. */
  readonly plain = input(false);
  readonly hint = input('');
  readonly error = input('');
  /** Takes the focus when it appears, for a line just added. */
  readonly first = input(false);

  protected readonly id = `cell-${++made}`;
  protected readonly described = computed(
    () => [this.error() && `${this.id}-error`, this.hint() && `${this.id}-hint`].filter(Boolean).join(' ') || null,
  );

  constructor() {
    afterNextRender({
      write: () => {
        if (this.first()) document.getElementById(this.id)?.focus();
      },
    });
  }
}
