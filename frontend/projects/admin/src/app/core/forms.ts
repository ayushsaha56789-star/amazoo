import { afterNextRender, Component, computed, inject, Injector, input, signal } from '@angular/core';
import { Messages } from 'ui';

import { Refused, why } from './server';

/** The values of a form as it was sent, read by the names of its fields. */
export interface Values {
  /** The text of a field, without spaces at the ends. */
  text(name: string): string;
  /** A password exactly as it was typed. */
  secret(name: string): string;
  /** The values of the ticked boxes of that name. */
  all(name: string): string[];
}

/**
 * One form while it talks with the server: busy meanwhile, and afterwards each mistake at its own field, which gets the
 * focus. What belongs to no field of the form appears above its button. Make it as a field of a component.
 */
export class FormState {
  readonly busy = signal(false);
  readonly wrong = signal<Readonly<Record<string, string>>>({});
  readonly general = signal('');
  private readonly injector = inject(Injector);

  /** What is wrong with one field, or nothing. */
  at(name: string): string {
    return this.wrong()[name] ?? '';
  }

  clear(): void {
    this.wrong.set({});
    this.general.set('');
  }

  /** Sends the form with what "work" does. True when it worked. */
  async send(event: Event, work: (values: Values) => Promise<unknown>): Promise<boolean> {
    event.preventDefault();
    const form = event.target as HTMLFormElement;
    if (this.busy()) return false;
    const data = new FormData(form);
    const values: Values = {
      text: (name) => String(data.get(name) ?? '').trim(),
      secret: (name) => String(data.get(name) ?? ''),
      all: (name) => data.getAll(name).map(String),
    };
    this.busy.set(true);
    this.clear();
    try {
      await work(values);
      return true;
    } catch (e) {
      const names = new Set([...form.elements].map((field) => (field as HTMLInputElement).name).filter(Boolean));
      const at = e instanceof Refused ? Object.fromEntries(Object.entries(e.fields).filter(([name]) => names.has(name))) : {};
      this.wrong.set(at);
      this.general.set(Object.keys(at).length ? '' : why(e));
      afterNextRender(
        { write: () => form.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus() },
        { injector: this.injector },
      );
      return false;
    } finally {
      this.busy.set(false);
    }
  }
}

let made = 0;

/** A label, a box to type in, a hint and what is wrong with it. The form reads what is typed by the name. */
@Component({
  selector: 'admin-field',
  template: `
    <label class="l" [for]="id">{{ label() }}</label>
    <input
      class="field-in"
      [id]="id"
      [name]="name()"
      [type]="type()"
      [value]="value()"
      [attr.autocomplete]="autocomplete()"
      [attr.inputmode]="inputmode()"
      [attr.maxlength]="maxlength()"
      [attr.spellcheck]="plain() ? false : null"
      [attr.autocapitalize]="plain() ? 'none' : null"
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
export class Field {
  readonly label = input.required<string>();
  readonly name = input.required<string>();
  readonly type = input<'text' | 'email' | 'tel' | 'password'>('text');
  readonly value = input('');
  readonly autocomplete = input('off');
  readonly inputmode = input<'text' | 'numeric' | 'decimal' | 'email' | 'tel' | null>(null);
  readonly maxlength = input<number | null>(null);
  /** Codes, e-mail addresses and passwords: no spelling help and no capital letter at the start. */
  readonly plain = input(false);
  readonly hint = input('');
  readonly error = input('');
  /** Takes the focus when it appears, for the first field of a new step. */
  readonly first = input(false);

  protected readonly id = `field-${++made}`;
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

/** Puts text on the clipboard, and says so at the bottom. */
export async function copy(messages: Messages, text: string, what: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(text);
    messages.say(`${what} copied.`);
  } catch {
    messages.say('Copying did not work here. Please select the text and copy it.');
  }
}
