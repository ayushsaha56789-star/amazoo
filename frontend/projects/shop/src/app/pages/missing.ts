import { Component, inject, RESPONSE_INIT } from '@angular/core';
import { RouterLink } from '@angular/router';

@Component({
  selector: 'shop-missing',
  imports: [RouterLink],
  template: `
    <div class="in plain">
      <h1 class="d" tabindex="-1">This page is not here</h1>
      <p class="m">The product may be gone, or the address may have a mistake in it.</p>
      <a class="btn p" routerLink="/">Go to the shop</a>
    </div>
  `,
  styleUrl: './plain.css',
})
export class Missing {
  constructor() {
    const answer = inject(RESPONSE_INIT, { optional: true });
    if (answer) answer.status = 404;
  }
}
