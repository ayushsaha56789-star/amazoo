import { inject, Service } from '@angular/core';
import type { ComplaintAsk, ComplaintPage, ComplaintRow, MyComplaints } from 'ui';

import { API_BASE, Refused } from './api';
import { Wrong } from './orders';
import { injectWords } from '../words/t';

const PATIENCE = 15_000;

/**
 * Complaints, made without writing to anyone. They are kept with the account, so a guest has none, and nothing is kept
 * in the browser: every question goes to the server. Only the browser asks.
 */
@Service()
export class Complaints {
  private readonly words = injectWords();

  private readonly base = inject(API_BASE);

  /** The complaints of the account, newest first; none for a guest. */
  async mine(): Promise<ComplaintRow[]> {
    return (await this.ask<MyComplaints>('/api/shop/complaints')).rows;
  }

  /** Makes a complaint; a text confirms it at once with its number. */
  make(ask: ComplaintAsk): Promise<ComplaintPage> {
    return this.ask('/api/shop/complaints', ask);
  }

  /** One complaint of the account, with everything written: C-123456. */
  one(number: string): Promise<ComplaintPage> {
    return this.ask(`/api/shop/complaints/${encodeURIComponent(number)}`);
  }

  /** Adds to an open complaint. */
  write(number: string, words: string): Promise<ComplaintPage> {
    return this.ask(`/api/shop/complaints/${encodeURIComponent(number)}/messages`, { words });
  }

  private async ask<T>(path: string, body?: unknown): Promise<T> {
    let response: Response;
    try {
      response = await fetch(this.base + path, {
        method: body === undefined ? 'GET' : 'POST',
        headers: { accept: 'application/json', ...(body === undefined ? {} : { 'content-type': 'application/json' }) },
        body: body === undefined ? undefined : JSON.stringify(body),
        cache: 'no-store',
        signal: AbortSignal.timeout(PATIENCE),
      });
    } catch {
      throw new Refused(0, this.words.t('We cannot reach the shop. Check your connection and try again.'));
    }
    if (response.ok) return response.json();
    const problem: { detail?: string; fields?: Record<string, string> } = await response.json().catch(() => ({}));
    throw new Wrong(response.status, problem.detail ? this.words.tx(problem.detail) : this.words.t('That did not work. Please try again.'), this.words.txEach(problem.fields ?? {}));
  }
}
