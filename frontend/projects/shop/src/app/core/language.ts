import { DOCUMENT, isPlatformBrowser } from '@angular/common';
import { inject, PLATFORM_ID, REQUEST, Service } from '@angular/core';
import { Meta } from '@angular/platform-browser';
import { type Language, Words } from 'ui';

const YEAR = 31_536_000;

/** The language a person chose, from the cookies of the browser: only "hi" counts as Hindi, anything else is English. */
export function languageOf(cookies: string | null | undefined): Language {
  return /(?:^|;\s*)lang=hi(?:;|$)/.test(cookies ?? '') ? 'hi' : 'en';
}

/**
 * The language the shop speaks to this person: English, or Hindi once they choose it at the foot of a page. It is kept
 * in a cookie for a year, so the server makes the first page in it, and the browser loads the Hindi words before it
 * takes that page over, so that nothing shows in English on the way.
 */
@Service()
export class Languages {
  private readonly document = inject(DOCUMENT);
  private readonly words = inject(Words);
  private readonly meta = inject(Meta);
  private readonly cookies = isPlatformBrowser(inject(PLATFORM_ID))
    ? this.document.cookie
    : inject(REQUEST, { optional: true })?.headers.get('cookie');

  /** Speaks the person's language from the first page on: the app waits for it before it shows anything. */
  async start(): Promise<void> {
    if (languageOf(this.cookies) !== 'hi') return;
    const { HI } = await import('../words/hi');
    this.words.use('hi', HI);
    this.document.documentElement.lang = 'hi-IN';
    const about = this.meta.getTag('name="description"');
    if (about) this.meta.updateTag({ name: 'description', content: this.words.tx(about.content) });
  }

  /** Keeps another language for a year, and shows this page again in it. */
  choose(language: Language): void {
    const safe = this.document.location.protocol === 'https:' ? '; secure' : '';
    this.document.cookie = `lang=${language}; path=/; max-age=${YEAR}; samesite=lax${safe}`;
    this.document.location.reload();
  }
}
