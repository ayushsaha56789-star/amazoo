import { Component, resource } from '@angular/core';
import type { ShopInfo, Wall } from 'ui';

const ask = async <T>(path: string): Promise<T> => {
  const response = await fetch(path, { signal: AbortSignal.timeout(10_000) });
  if (!response.ok) throw new Error(String(response.status));
  return response.json();
};

/** Phase 0: shows that the admin website, the server and the database work together. Phase 1 brings the real pages. */
@Component({
  selector: 'admin-root',
  templateUrl: './app.html',
  styleUrl: './app.css',
})
export class App {
  protected readonly state = resource({
    loader: async () => {
      const [info, wall] = await Promise.all([ask<ShopInfo>('/api/shop'), ask<Wall>('/api/shop/products')]);
      return {
        name: info.name,
        departments: info.departments.length,
        products: wall.cards.length,
        soldOut: wall.cards.filter((c) => c.soldOut).length,
        place: `${info.place.name} ${info.place.pin}`,
      };
    },
  });
}
