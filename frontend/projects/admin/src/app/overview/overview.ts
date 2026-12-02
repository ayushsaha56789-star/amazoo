import { Component, computed, inject, resource } from '@angular/core';
import type { ShopInfo, Wall } from 'ui';

import { Server, why } from '../core/server';
import { Staff } from '../core/staff';

/** The first page after signing in: that the server and the database work, and the shop in a few numbers. */
@Component({
  selector: 'admin-overview',
  template: `
    <div class="in page">
      <h1 class="d">Overview</h1>
      <p>Hello {{ name() }}.</p>
      @if (state.error()) {
        <p class="err" role="alert">{{ trouble() }}</p>
        <div><button class="btn p" type="button" (click)="state.reload()">Try again</button></div>
      } @else if (state.value(); as s) {
        <p>The server and the database are running.</p>
        <dl class="panel facts">
          <div>
            <dt>Shop</dt>
            <dd>{{ s.name }}</dd>
          </div>
          <div>
            <dt>Departments</dt>
            <dd>{{ s.departments }}</dd>
          </div>
          <div>
            <dt>Products shown</dt>
            <dd>{{ s.products }}</dd>
          </div>
          <div>
            <dt>Sold out</dt>
            <dd>{{ s.soldOut }}</dd>
          </div>
          <div>
            <dt>Home area</dt>
            <dd>{{ s.place }}</dd>
          </div>
        </dl>
      } @else {
        <p class="m" role="status">Asking the server.</p>
      }
    </div>
  `,
})
export class Overview {
  private readonly server = inject(Server);
  private readonly staff = inject(Staff);

  protected readonly name = computed(() => this.staff.me()?.name ?? '');
  protected readonly state = resource({
    loader: async () => {
      const [info, wall] = await Promise.all([
        this.server.get<ShopInfo>('/api/shop'),
        this.server.get<Wall>('/api/shop/products'),
      ]);
      return {
        name: info.name,
        departments: info.departments.length,
        products: wall.cards.length,
        soldOut: wall.cards.filter((c) => c.soldOut).length,
        place: `${info.place.name} ${info.place.pin}`,
      };
    },
  });
  protected readonly trouble = computed(() => why(this.state.error()));
}
