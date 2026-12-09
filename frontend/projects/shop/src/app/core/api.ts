import { inject, InjectionToken, makeStateKey, Service, TransferState } from '@angular/core';
import { injectWords } from '../words/t';

/** Where the server is. Empty in the browser: the same address as the website. */
export const API_BASE = new InjectionToken<string>('API_BASE', { factory: () => '' });

const FRESH = 60_000;
const PATIENCE = 10_000;
const MOST_KEPT = 100;

/** The server answered, but not with what was asked for. The message is a sentence for people. */
export class Refused extends Error {
  constructor(
    readonly status: number,
    message: string,
  ) {
    super(message);
  }
}

/** Asks the server. Answers are kept for a minute, so going back is immediate. */
@Service()
export class Api {
  private readonly words = injectWords();

  private readonly base = inject(API_BASE);
  private readonly carried = inject(TransferState);
  private readonly kept = new Map<string, { until: number; answer: Promise<unknown> }>();

  get<T>(path: string): Promise<T> {
    const kept = this.kept.get(path);
    if (kept && kept.until > Date.now()) return kept.answer as Promise<T>;
    const answer = this.ask<T>(path);
    this.kept.delete(path);
    this.kept.set(path, { until: Date.now() + FRESH, answer });
    for (const oldest of this.kept.keys()) if (this.kept.size > MOST_KEPT) this.kept.delete(oldest);
    answer.catch(() => this.kept.delete(path));
    return answer;
  }

  /** Loads early what will probably be asked for next. */
  prepare(path: string): void {
    this.get(path).catch(() => undefined);
  }

  /** Tells the server something that nobody waits for, even when the page is about to close. */
  tell(path: string, what: unknown): void {
    fetch(this.base + path, {
      method: 'POST',
      keepalive: true,
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify(what),
    }).catch(() => undefined);
  }

  private async ask<T>(path: string): Promise<T> {
    // what the page was made from on the server comes along with the page
    const key = makeStateKey<T>(path);
    const carried = this.carried.get(key, null);
    if (carried !== null) {
      this.carried.remove(key);
      return carried;
    }
    const response = await fetch(this.base + path, {
      headers: { accept: 'application/json' },
      signal: AbortSignal.timeout(PATIENCE),
    });
    if (!response.ok) {
      const problem: { detail?: string } = await response.json().catch(() => ({}));
      throw new Refused(
        response.status,
        problem.detail
          ? this.words.tx(problem.detail)
          : this.words.t('That did not work. Please try again.'),
      );
    }
    const answer: T = await response.json();
    if (this.base) this.carried.set(key, answer);
    return answer;
  }
}
