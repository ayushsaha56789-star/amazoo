import { isPlatformBrowser } from '@angular/common';
import { DOCUMENT, inject, PLATFORM_ID, REQUEST, Service, signal } from '@angular/core';

const YEAR = 31_536_000;

/** The PIN code the person gave. A cookie, so the first page from the server already has the right delivery day. */
@Service()
export class Pin {
  private readonly document = inject(DOCUMENT);
  private readonly kept = signal(
    this.read(
      isPlatformBrowser(inject(PLATFORM_ID))
        ? this.document.cookie
        : inject(REQUEST, { optional: true })?.headers.get('cookie'),
    ),
  );
  readonly code = this.kept.asReadonly();

  keep(code: string): void {
    const safe = this.document.location.protocol === 'https:' ? '; secure' : '';
    this.document.cookie = `pin=${code}; path=/; max-age=${YEAR}; samesite=lax${safe}`;
    this.kept.set(code);
  }

  private read(cookies: string | null | undefined): string {
    return /(?:^|;\s*)pin=([1-9]\d{5})(?:;|$)/.exec(cookies ?? '')?.[1] ?? '';
  }
}
