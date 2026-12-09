import { Service, signal } from '@angular/core';

const PATIENCE = 15_000;
const TROUBLE = 'That did not work. Please try again.';
const AWAY = 'The server cannot be reached. Please check the connection and try again.';

/**
 * The server answered, but not with what was asked for. The message is a sentence for people, and "fields" holds one
 * for each field of a form that needs another look. Status 0: the server could not be reached at all.
 */
export class Refused extends Error {
  constructor(
    readonly status: number,
    message: string,
    readonly fields: Readonly<Record<string, string>> = {},
  ) {
    super(message);
  }
}

/** What went wrong, in words for people, whatever went wrong. */
export const why = (e: unknown): string => (e instanceof Refused ? e.message : TROUBLE);

/** What the server says about one field of a form, or nothing. */
export const about = (e: unknown, field: string): string => (e instanceof Refused ? (e.fields[field] ?? '') : '');

/**
 * Talks with the server. Every change carries the key from the cookie "XSRF-TOKEN" in a header: only pages of this
 * website can read that cookie, so no other website can make changes in the name of somebody signed in here.
 */
@Service()
export class Server {
  /** Counts the times the server no longer knew who this is. The frame then asks to sign in again. */
  readonly gone = signal(0);

  get<T>(path: string): Promise<T> {
    return this.ask<T>('GET', path);
  }

  send<T = void>(method: 'POST' | 'PUT' | 'DELETE', path: string, body?: unknown): Promise<T> {
    return this.ask<T>(method, path, body);
  }

  private async ask<T>(method: string, path: string, body?: unknown): Promise<T> {
    const headers: Record<string, string> = { accept: 'application/json' };
    if (method !== 'GET') {
      // the server hands out the key with its first answer
      if (!key()) await this.ask('GET', '/api/staff/me');
      headers['x-xsrf-token'] = key();
    }
    if (body !== undefined) headers['content-type'] = 'application/json';
    let response: Response;
    try {
      response = await fetch(path, {
        method,
        headers,
        body: body === undefined ? undefined : JSON.stringify(body),
        signal: AbortSignal.timeout(PATIENCE),
      });
    } catch {
      throw new Refused(0, AWAY);
    }
    if (!response.ok) {
      const problem: { detail?: string; fields?: Record<string, string> } = await response.json().catch(() => ({}));
      if (response.status === 401 && /^\/api\/(admin|seller)\//.test(path)) this.gone.update((n) => n + 1);
      throw new Refused(response.status, problem.detail || TROUBLE, problem.fields ?? {});
    }
    if (response.status === 204) return undefined as T;
    return response.json();
  }
}

function key(): string {
  const found = /(?:^|;\s*)XSRF-TOKEN=([^;]*)/.exec(document.cookie)?.[1];
  return found ? decodeURIComponent(found) : '';
}
