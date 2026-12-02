import { inject } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';

/**
 * Changes what the address asks for, such as ?q=shirt&page=2, so that Back, a bookmark and a shared link show the same
 * list. The frame puts the focus at the top of every new page; "keep" takes it back to the control that was used.
 * Make it as a field of a component.
 */
export class Query {
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);

  /** Null takes a value out of the address. */
  async set(values: Readonly<Record<string, string | null>>, keep?: HTMLElement | null): Promise<void> {
    await this.router.navigate([], { relativeTo: this.route, queryParams: values, queryParamsHandling: 'merge' });
    keep?.focus();
  }
}

/** A page number from the address: 1 when there is none or it is not a number. */
export const pageNumber = (text: string | undefined): number => Math.max(1, Math.trunc(Number(text)) || 1);
