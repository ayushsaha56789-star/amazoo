import { computed, inject, Service, signal } from '@angular/core';
import type { Me } from 'ui';

import { Server } from './server';

export type Role = Me['roles'][number];

/** The names of the kinds of work, as the pages say them. */
export const ROLE_NAMES: Readonly<Record<Role, string>> = {
  OWNER: 'Owner',
  PRODUCTS: 'Products and stock',
  PRICES: 'Prices',
  PACKING: 'Packing',
  MONEY: 'Money',
  ANSWERS: 'Answering shoppers',
  SELLER: 'Seller',
};

/** Who uses the admin website, and how far they have come in signing in. */
@Service()
export class Staff {
  private readonly server = inject(Server);

  /** Null until the server has answered once. */
  readonly me = signal<Me | null>(null);
  readonly signedIn = computed(() => this.me()?.stage === 'IN');
  readonly owner = computed(() => this.may('OWNER'));
  /** A seller sees only their own page, and their account. */
  readonly seller = computed(() => this.me()?.roles.includes('SELLER') ?? false);

  async load(): Promise<Me> {
    const me = await this.server.get<Me>('/api/staff/me');
    this.me.set(me);
    return me;
  }

  /** Owners may do everything. A list of kinds of work: any one of them is enough. */
  may(role: Role | readonly Role[]): boolean {
    const roles = this.me()?.roles ?? [];
    return roles.includes('OWNER') || (typeof role === 'string' ? [role] : role).some((r) => roles.includes(r));
  }

  /** The server answered a step of signing in with who this is now. */
  took(me: Me): void {
    this.me.set(me);
  }

  /** Is this the person signed in? The server tells the others apart by their e-mail address. */
  isMe(email: string): boolean {
    return this.me()?.email?.toLowerCase() === email.toLowerCase();
  }

  async signOut(): Promise<void> {
    await this.server.send('POST', '/api/staff/sign-out');
    await this.load();
  }
}
