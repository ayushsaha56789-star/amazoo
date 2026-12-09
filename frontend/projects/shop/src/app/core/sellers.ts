import { inject, Service } from '@angular/core';
import type { SellerAsk, SellerSignUp } from 'ui';

import { injectWords } from '../words/t';
import { API_BASE, Refused } from './api';
import { Wrong } from './orders';

const PATIENCE = 15_000;

/**
 * Applying to sell on the shop. An application is kept with the mobile number of the account, so a guest sees only
 * the states, and nothing is kept in the browser: every question goes to the server. Only the browser asks.
 */
@Service()
export class Sellers {
  private readonly base = inject(API_BASE);
  private readonly words = injectWords();

  /** Whether the browser is signed in, its mobile number and email address, and its applications, newest first. */
  page(): Promise<SellerSignUp> {
    return this.ask('/api/shop/sellers');
  }

  /** Sends an application; the owner of the shop reads it and decides. */
  apply(ask: SellerAsk): Promise<SellerSignUp> {
    return this.ask('/api/shop/sellers', ask);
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
    throw new Wrong(
      response.status,
      problem.detail ? this.words.tx(problem.detail) : this.words.t('That did not work. Please try again.'),
      this.words.txEach(problem.fields ?? {}),
    );
  }
}
