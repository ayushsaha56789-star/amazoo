import { Component, computed, inject, input, linkedSignal, output } from '@angular/core';
import type { WordKind, WordLine, WordsPage } from 'ui';

import { Choice } from '../catalogue/fields';
import { moved } from '../catalogue/words';
import { Field, FormState } from '../core/forms';
import { Server } from '../core/server';

/** What a new line starts with, such as the words of a search that found nothing. */
export interface WordStart {
  kind: string;
  words: string;
}

/** "a, b , c" becomes ["a", "b", "c"]. */
export const wordsOf = (text: string): string[] =>
  text
    .split(/[,،\n]/)
    .map((w) => w.trim().replace(/\s+/g, ' '))
    .filter(Boolean);

/** A new line of the word list, or a change to one: what kind of words, the words, what they mean and the chip. */
@Component({
  selector: 'admin-word-form',
  imports: [Field, Choice],
  template: `
    <form class="form" novalidate (submit)="save($event)">
      <admin-choice
        label="What these words are"
        name="kind"
        [options]="choices()"
        [value]="kind()"
        [hint]="about()?.help ?? ''"
        [error]="form.at('kind')"
        (change)="pick($event)"
      />
      <admin-field
        label="The words, with commas between them"
        name="words"
        hint="As shoppers type them, in any language written in English letters, such as: brolly, chhatri"
        [value]="wordsText()"
        [maxlength]="500"
        [first]="first()"
        [error]="form.at('words')"
      />
      @if (about()?.value) {
        <admin-field
          label="What they mean"
          name="value"
          [hint]="meaningHint()"
          [value]="line()?.value ?? ''"
          [maxlength]="80"
          [error]="form.at('value')"
        />
      }
      @if (about()?.label) {
        <admin-field
          label="Chip above the results"
          name="label"
          [hint]="chipHint()"
          [value]="line()?.label ?? ''"
          [maxlength]="60"
          [error]="form.at('label')"
        />
      }
      @if (form.general(); as said) {
        <p class="err" role="alert">{{ said }}</p>
      }
      <div class="row">
        <button class="btn p" [disabled]="form.busy()">{{ line() ? 'Save the change' : 'Teach the search' }}</button>
        <button class="btn" type="button" (click)="cancel.emit()">Cancel</button>
      </div>
    </form>
  `,
})
export class WordForm {
  readonly kinds = input.required<readonly WordKind[]>();
  /** The line to change; none for a new line. */
  readonly line = input<WordLine>();
  readonly start = input<WordStart>();
  /** Takes the focus when it appears. */
  readonly first = input(true);
  readonly saved = output<WordsPage>();
  readonly cancel = output<void>();

  private readonly server = inject(Server);

  protected readonly form = new FormState();
  protected readonly kind = linkedSignal(() => this.line()?.kind ?? this.start()?.kind ?? 'word');
  protected readonly about = computed(() => this.kinds().find((k) => k.code === this.kind()));
  protected readonly choices = computed(() => this.kinds().map((k) => ({ value: k.code, label: k.name })));
  protected readonly wordsText = computed(() => this.line()?.words.join(', ') ?? this.start()?.words ?? '');
  protected readonly meaningHint = computed(() => {
    switch (this.kind()) {
      case 'word':
        return 'A word that is on the products, such as: umbrella';
      case 'colour':
        return 'The colour as the products have it, such as: red';
      case 'origin':
        return 'The country, such as: India';
      default:
        return 'A tag of the products, such as: rain';
    }
  });
  protected readonly chipHint = computed(() =>
    this.about()?.value
      ? 'What the chip says, such as: Rain. {word} stands for the word that was typed. Empty: the meaning.'
      : 'What the chip says, such as: Fastest delivery. {word} stands for the word that was typed.',
  );

  protected pick(event: Event): void {
    const target = event.target as HTMLElement;
    if (target instanceof HTMLSelectElement) this.kind.set(target.value);
  }

  protected async save(event: Event): Promise<void> {
    let page: WordsPage | undefined;
    const done = await this.form.send(event, async (v) => {
      const kind = this.about();
      const text = {
        kind: this.kind(),
        words: wordsOf(v.text('words')),
        value: kind?.value ? v.text('value') : '',
        label: kind?.label ? v.text('label') : '',
      };
      const line = this.line();
      try {
        page = line
          ? await this.server.send<WordsPage>('PUT', `/api/admin/words/${line.id}`, text)
          : await this.server.send<WordsPage>('POST', '/api/admin/words', text);
      } catch (e) {
        throw moved(e, (field) => (field.startsWith('words[') ? { field: 'words' } : null));
      }
    });
    if (done && page) this.saved.emit(page);
  }
}
