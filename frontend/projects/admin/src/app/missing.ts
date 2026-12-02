import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';

/** An address that leads nowhere. */
@Component({
  selector: 'admin-missing',
  imports: [RouterLink],
  template: `
    <div class="in page">
      <h1 class="d">This page is not here</h1>
      <p>The address may have a mistake in it, or the page has moved.</p>
      <div><a class="btn p" routerLink="/">Go to the overview</a></div>
    </div>
  `,
})
export class Missing {}
