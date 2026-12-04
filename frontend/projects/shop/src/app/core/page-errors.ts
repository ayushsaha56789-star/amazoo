import { isPlatformServer } from '@angular/common';
import { DOCUMENT, ErrorHandler, inject, Injector, PLATFORM_ID, Service } from '@angular/core';
import { type ActivatedRouteSnapshot, Router } from '@angular/router';

import { Api, Refused } from './api';

/** At most this many failures are told of from one visit to the shop: the first say the most. */
const MOST = 5;

/** How much of the words of a failure is sent: the server takes at most 4 KB in all. */
const LONGEST = 500;

/** How many places in the files of the shop are sent, from where it went wrong. */
const PLACES = 8;

/** A place in a file, at the end of a line of a stack: "at f (https://…/main-X.js:1:2)", or "f@https://…:1:2". */
const PLACE = /(?:^|[\s(@])((?:https?|file):\/\/[^\s()@]+):(\d+):(\d+)\)?$/;

/** Failures that are nobody's to fix: the person went elsewhere, or waited too long for an answer. */
const NAMES = new Set(['AbortError', 'TimeoutError', 'ChunkLoadError']);

/** The same, by their words: the shop could not be reached, or a newer version of it is online. */
const PASSING = [
  /^Failed to fetch/, // Chrome
  /^NetworkError when attempting to fetch/, // Firefox
  /^Load failed$/, // Safari
  /^fetch failed$/, // the server that makes the pages
  /^The network connection was lost|^The Internet connection appears to be offline/,
  /dynamically imported module|Importing a module script/i,
  /^ResizeObserver loop/,
];

/** What is told of a failure: its name and words, and the places in the files of the shop it went through. */
export interface Told {
  readonly what: string;
  /** One place a line, such as "/main-QSB2SOWM.js:1:23456". */
  readonly lines: string;
}

/**
 * What a failure says, when it is the shop's to fix: of its places, only those in the files of the shop itself are
 * kept. In a browser "origin" is where the shop is, such as "https://amazoo.example"; without one, the files are on
 * the disk of the server that made the page.
 */
export function described(error: unknown, origin: string | null): Told | null {
  if (!(error instanceof Error) || passing(error)) return null;
  const head = error.message ? `${error.name}: ${error.message}` : error.name;
  const stack = error.stack ?? '';
  // Chrome puts the words first, and they may end like a place
  const lines = (stack.startsWith(head) ? stack.slice(head.length) : stack).split('\n');
  const places: string[] = [];
  for (const line of lines) {
    const found = PLACE.exec(line.trim());
    const file = found ? own(found[1], origin) : null;
    if (found && file) places.push(`/${file}:${found[2]}:${found[3]}`);
    if (places.length === PLACES) break;
  }
  return places.length ? { what: head.slice(0, LONGEST), lines: places.join('\n') } : null;
}

/** The pattern of a page, such as "/p/:slug", without what is in its address; nothing before a page is open. */
export function pattern(root: ActivatedRouteSnapshot | null): string | undefined {
  let route = root?.firstChild;
  if (!route) return undefined;
  const parts: string[] = [];
  for (; route; route = route.firstChild) if (route.routeConfig?.path) parts.push(route.routeConfig.path);
  return `/${parts.join('/')}`;
}

/**
 * Tells the server of a failure in a page, so the owners hear of it: each one once, and the first five of a visit.
 * The server keeps only the name of the failure, the pattern of the page and the places in the files of the shop, and
 * blanks out in the rest of its words whatever could be a person's.
 */
@Service()
export class PageErrors {
  private readonly injector = inject(Injector);
  private readonly document = inject(DOCUMENT);
  private readonly made = isPlatformServer(inject(PLATFORM_ID));
  private readonly told = new Set<string>();

  /** "page" is where it happened when that is not the page that is open, such as a page that could not be opened. */
  report(error: unknown, page?: ActivatedRouteSnapshot | null): void {
    try {
      if (this.told.size >= MOST) return;
      const failure = described(error, this.made ? null : this.document.location.origin);
      if (!failure) return;
      const key = `${failure.what}\n${failure.lines.split('\n', 1)[0]}`;
      if (this.told.has(key)) return;
      this.told.add(key);
      this.injector.get(Api).tell('/api/shop/page-error', {
        what: failure.what,
        where: pattern(page === undefined ? this.open() : page),
        lines: failure.lines,
        made: this.made,
      });
    } catch {
      // telling of a failure must never be a failure of its own
    }
  }

  /** The page that is open. */
  private open(): ActivatedRouteSnapshot | null {
    try {
      return this.injector.get(Router).routerState.snapshot.root;
    } catch {
      return null; // a failure while the shop starts, before it can find its way
    }
  }
}

/** Shows a failure where Angular would, then tells the server of it. */
@Service()
export class ShopErrors extends ErrorHandler {
  private readonly errors = inject(PageErrors);

  override handleError(error: unknown): void {
    super.handleError(error);
    this.errors.report(error);
  }
}

/** Whether a failure is nobody's to fix, or came of one that is. */
function passing(error: Error, depth = 0): boolean {
  // the server knows of what it refused, and keeps its own failures
  if (error instanceof Refused || NAMES.has(error.name) || PASSING.some((words) => words.test(error.message))) {
    return true;
  }
  // the browser hides what went wrong in a file of others, such as an add-on of the browser
  if (typeof Event !== 'undefined' && error.cause instanceof Event) return true;
  return depth < 3 && error.cause instanceof Error && passing(error.cause, depth + 1);
}

/** The name of a file of the shop itself, from its address; nothing for files of others. */
function own(address: string, origin: string | null): string | null {
  try {
    const url = new URL(address);
    const mine = origin === null ? url.protocol === 'file:' : url.origin === origin;
    return mine ? (url.pathname.split('/').pop() ?? null) : null;
  } catch {
    return null;
  }
}
