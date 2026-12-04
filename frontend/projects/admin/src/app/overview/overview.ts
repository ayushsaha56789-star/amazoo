import { Component, computed, inject, resource } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { OpenProblems, ShopInfo, Wall } from 'ui';

import { Server, why } from '../core/server';
import { Staff } from '../core/staff';

/**
 * The first page after signing in: that the server and the database work, and the shop in a few numbers. Owners
 * also see how many problems of the server are open.
 */
@Component({
  selector: 'admin-overview',
  imports: [RouterLink],
  template: `
    <div class="in page">
      <h1 class="d">Overview</h1>
      <p>Hello {{ name() }}.</p>
      @if (state.error()) {
        <p class="err" role="alert">{{ trouble() }}</p>
        <div><button class="btn p" type="button" (click)="state.reload()">Try again</button></div>
      } @else if (state.value(); as s) {
        <p class="live"><span class="dot" aria-hidden="true"></span>The server and the database are running.</p>
        <dl class="tiles">
          <div class="panel">
            <dt>Products shown</dt>
            <dd class="big">{{ s.products }}</dd>
          </div>
          <div class="panel">
            <dt>Departments</dt>
            <dd class="big">{{ s.departments }}</dd>
          </div>
          <div class="panel">
            <dt>Sold out</dt>
            <dd class="big">{{ s.soldOut }}</dd>
          </div>
          <div class="panel">
            <dt>Shop</dt>
            <dd>{{ s.name }}</dd>
          </div>
          <div class="panel">
            <dt>Home area</dt>
            <dd>{{ s.place }}</dd>
          </div>
          @if (problems.value(); as p) {
            <div class="panel" [class.bad]="p.open > 0">
              <dt>Open problems</dt>
              <dd class="big">{{ p.open }}</dd>
              <dd class="see"><a class="lk" routerLink="/problems">See the problems</a></dd>
            </div>
          }
        </dl>
      } @else {
        <p class="m" role="status">Asking the server.</p>
      }
    </div>
  `,
  styles: `
    /* a light that breathes while the server answers */
    .live {
      display: flex;
      align-items: center;
      gap: 10px;
    }
    .dot {
      flex: none;
      width: 10px;
      height: 10px;
      border-radius: 50%;
      background: var(--acc);
      animation: breathe 2.4s ease-out infinite;
    }
    @keyframes breathe {
      from {
        box-shadow: 0 0 0 0 color-mix(in oklab, var(--acc) 50%, transparent);
      }
      to {
        box-shadow: 0 0 0 10px transparent;
      }
    }
    /* the shop in a few numbers: one tile each, as many in a row as fit */
    .tiles {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(min(100%, 150px), 1fr));
      gap: 12px;
    }
    .tiles > div {
      display: grid;
      gap: 6px;
      align-content: start;
      animation: rise var(--t-page) var(--ease) both;
    }
    .tiles > div:nth-child(2) {
      animation-delay: 40ms;
    }
    .tiles > div:nth-child(3) {
      animation-delay: 80ms;
    }
    .tiles > div:nth-child(4) {
      animation-delay: 120ms;
    }
    .tiles > div:nth-child(5) {
      animation-delay: 160ms;
    }
    .tiles > div:nth-child(6) {
      animation-delay: 200ms;
    }
    dt {
      color: var(--mut);
      font-size: 14px;
      font-weight: 500;
    }
    dd {
      font-size: 20px;
      line-height: 1.25;
      font-weight: 650;
      overflow-wrap: anywhere;
    }
    .big {
      font-size: 36px;
      line-height: 1.1;
      font-weight: 750;
      letter-spacing: -0.03em;
      font-variant-numeric: tabular-nums;
    }
    .bad .big {
      color: var(--sig);
    }
    .see {
      font-size: 14px;
      line-height: 24px;
      font-weight: 500;
    }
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
  /** Only for owners; nothing, and no trouble shown, when the server does not answer it. */
  protected readonly problems = resource({
    params: () => (this.staff.owner() ? true : undefined),
    loader: () => this.server.get<OpenProblems>('/api/admin/problems/open').catch(() => null),
  });
}
