import { Component, DOCUMENT, inject, RESPONSE_INIT } from '@angular/core';

import { T } from '../words/t';

@Component({
  selector: 'shop-trouble',
  imports: [T],
  template: `
    <div class="in plain">
      <h1 class="d" tabindex="-1">{{ 'We cannot show this page right now' | t }}</h1>
      <p class="m">{{ 'It is our mistake, and nothing of yours is lost. Please try again in a minute.' | t }}</p>
      <button class="btn p" type="button" (click)="again()">{{ 'Try again' | t }}</button>
    </div>
  `,
  styleUrl: './plain.css',
})
export class Trouble {
  private readonly document = inject(DOCUMENT);

  constructor() {
    const answer = inject(RESPONSE_INIT, { optional: true });
    if (answer) answer.status = 503;
  }

  protected again(): void {
    this.document.location.reload();
  }
}
