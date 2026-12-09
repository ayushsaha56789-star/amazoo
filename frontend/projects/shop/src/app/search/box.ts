import { afterNextRender, Component, DestroyRef, ElementRef, inject, input, linkedSignal, output, signal, viewChild } from '@angular/core';
import { Icon, Messages } from 'ui';

import { Pages } from '../core/pages';
import { LONGEST, tidy } from './asked';
import { Speech } from './speech';
import { T, w } from '../words/t';

const PAUSE = 250;
const ALLOWED = 'speech-explained';

/** The search box. It is asked in normal words, typed or spoken, and answers while somebody types. */
@Component({
  selector: 'shop-box',
  imports: [Icon, T],
  templateUrl: './box.html',
  styleUrl: './box.css',
})
export class Box {
  readonly q = input.required<string>();
  /** Where the sentence goes as long as no script has loaded. */
  readonly action = input('/');
  /** What to look for, a moment after the last letter. */
  readonly ask = output<string>();
  /** The person has finished the sentence. */
  readonly enter = output<string>();
  readonly empty = output<void>();

  protected readonly speech = inject(Speech);
  protected readonly longest = LONGEST;
  private readonly messages = inject(Messages);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly field = viewChild.required<ElementRef<HTMLInputElement>>('field');
  private readonly mic = viewChild<ElementRef<HTMLButtonElement>>('mic');

  /** Letters that were typed before the page was ready must not get lost. */
  private readonly early = this.host.querySelector('input')?.value;
  private sent = '';
  private timer?: ReturnType<typeof setTimeout>;

  /** Follows the address, but an answer that comes late must not take back what was typed since. */
  protected readonly text = linkedSignal<string, string>({
    source: this.q,
    computation: (q, before) => (before ? (q === this.sent ? before.value : q) : (this.early ?? q)),
  });
  protected readonly explaining = signal(false);

  constructor() {
    const pages = inject(Pages);
    let watch: IntersectionObserver | undefined;
    pages.boxGone.set(false);
    afterNextRender(() => {
      if (tidy(this.text()) !== this.q()) this.later();
      watch = new IntersectionObserver((seen) => pages.boxGone.set(!seen.at(-1)?.isIntersecting), {
        rootMargin: '-60px 0px 0px 0px',
      });
      watch.observe(this.host);
    });
    inject(DestroyRef).onDestroy(() => {
      watch?.disconnect();
      pages.boxGone.set(true);
      clearTimeout(this.timer);
      this.speech.forget();
    });
  }

  protected type(text: string): void {
    this.speech.forget();
    this.text.set(text);
    this.later();
  }

  protected submit(event: Event): void {
    event.preventDefault();
    this.field().nativeElement.blur(); // the keyboard of a phone covers the answer
    this.send();
    this.enter.emit(this.sent);
  }

  protected clear(): void {
    this.speech.forget();
    clearTimeout(this.timer);
    this.text.set('');
    this.sent = '';
    this.field().nativeElement.focus();
    this.empty.emit();
  }

  protected speak(): void {
    if (this.speech.listening()) this.speech.stop();
    else if (explained()) this.listen();
    else this.explaining.update((now) => !now);
  }

  protected agree(): void {
    try {
      localStorage.setItem(ALLOWED, '1');
    } catch {
      // then it is explained again the next time
    }
    this.mic()?.nativeElement.focus();
    this.listen();
  }

  protected refuse(): void {
    this.explaining.set(false);
    this.field().nativeElement.focus();
  }

  private listen(): void {
    const before = this.text();
    this.explaining.set(false);
    clearTimeout(this.timer);
    this.text.set('');
    this.speech.listen(
      (words) => this.text.set(tidy(words)),
      (trouble) => {
        if (this.text()) {
          this.later();
          this.enter.emit(this.text());
          return;
        }
        this.text.set(before);
        if (trouble !== 'aborted') this.messages.say(excuse(trouble));
      },
    );
  }

  private later(): void {
    clearTimeout(this.timer);
    this.timer = setTimeout(() => this.send(), PAUSE);
  }

  private send(): void {
    clearTimeout(this.timer);
    this.sent = tidy(this.text());
    this.ask.emit(this.sent);
  }
}

function excuse(trouble: string): string {
  switch (trouble) {
    case 'not-allowed':
      return w('The microphone is switched off for this website. You can type instead.');
    case '':
    case 'no-speech':
      return w('We did not hear anything. Try again, or type.');
    default:
      return w('Speaking does not work right now. You can type instead.');
  }
}

function explained(): boolean {
  try {
    return localStorage.getItem(ALLOWED) === '1';
  } catch {
    return false;
  }
}
