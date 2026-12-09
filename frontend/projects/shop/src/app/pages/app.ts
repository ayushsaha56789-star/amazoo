import { afterNextRender, Component, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Icon, Messages } from 'ui';

import { Install } from '../core/install';
import { Shop } from '../core/shop';
import { T, injectWords } from '../words/t';

/**
 * How to keep the shop as an app on a phone or computer: it is this same website, in a window of its own, with its
 * icon among the other apps (app-manifest.ts). Chrome and Edge add it at the press of a button here; on every device
 * the page says the steps in the browser's own menu, as Safari has no button for a page.
 */
@Component({
  selector: 'shop-get-the-app',
  imports: [RouterLink, Icon, T],
  styleUrl: './policy.css',
  template: `
    @let name = shop.info()?.name ?? ('the shop' | t);
    <div class="in page">
      <div class="top">
        <h1 class="d" tabindex="-1">{{ 'Get the app' | t }}</h1>
        <p class="m">
          {{ 'Keep {name} on your phone or computer as an app: it opens with one press, in a window of its own. It is this same shop, so there is nothing to download from an app store.' | t: { name } }}
        </p>
      </div>

      @if (ready()) {
        @if (install.inApp()) {
          <p class="panel" role="status">{{ 'You are in the app now.' | t }}</p>
        } @else if (install.added()) {
          <p class="panel" role="status">{{ 'The app is added. You find it with your other apps.' | t }}</p>
        } @else if (install.offered()) {
          <section class="panel" aria-labelledby="here">
            <h2 class="h" id="here">{{ 'On this device' | t }}</h2>
            <p>{{ 'Your browser can add the app at once. It asks you before it does.' | t }}</p>
            <p><button class="btn p" type="button" (click)="add()"><ui-icon name="download" />{{ 'Install the app' | t }}</button></p>
          </section>
        }
      }

      <section class="panel" aria-labelledby="android">
        <h2 class="h" id="android">{{ 'On an Android phone' | t }}</h2>
        <ol>
          <li>{{ 'Open this page in Chrome.' | t }}</li>
          <li>{{ 'Press the menu, the three dots next to the address.' | t }}</li>
          <li>{{ 'Choose Install app, or Add to home screen and then Install.' | t }}</li>
        </ol>
      </section>

      <section class="panel" aria-labelledby="iphone">
        <h2 class="h" id="iphone">{{ 'On an iPhone or iPad' | t }}</h2>
        <ol>
          <li>{{ 'Open this page in Safari.' | t }}</li>
          <li>{{ 'Press Share, the square with an arrow pointing up. If you do not see it, press the three dots first.' | t }}</li>
          <li>{{ 'Choose Add to Home Screen, and then Add.' | t }}</li>
        </ol>
      </section>

      <section class="panel" aria-labelledby="computer">
        <h2 class="h" id="computer">{{ 'On a computer' | t }}</h2>
        <ol>
          <li>{{ 'Open this page in Chrome or Edge.' | t }}</li>
          <li>
            {{ 'Press the install button at the right end of the address bar, and then Install. Or look for Install in the browser\\'s menu, behind the three dots.' | t }}
          </li>
          <li>{{ 'In Safari on a Mac, choose File, and then Add to Dock.' | t }}</li>
        </ol>
      </section>

      <section class="panel" aria-labelledby="know">
        <h2 class="h" id="know">{{ 'Good to know' | t }}</h2>
        <ul>
          <li>{{ 'The app is the same shop: the same prices, orders and account.' | t }}</li>
          <li>{{ 'It needs the internet, like the website.' | t }}</li>
          <li>{{ 'It sends no notifications. We text you about your orders, as always.' | t }}</li>
          <li>{{ 'On an iPhone or iPad, the app does not share Safari\\'s sign-in: sign in once more in the app.' | t }}</li>
          <li>{{ 'To remove it, remove it as you would any other app.' | t }}</li>
        </ul>
      </section>

      <p class="also">
        <a class="lk" routerLink="/help">{{ 'Help and contact' | t }}</a>
        <a class="lk" routerLink="/privacy">{{ 'Privacy' | t }}</a>
      </p>
    </div>
  `,
})
export class GetTheApp {
  private readonly words = injectWords();

  protected readonly shop = inject(Shop);
  protected readonly install = inject(Install);
  private readonly messages = inject(Messages);

  /**
   * What this device can do is known only in the browser, and the page made on the server has none of it: so it comes
   * once the browser has taken the page over, as the two must be the same until then.
   */
  protected readonly ready = signal(false);

  constructor() {
    afterNextRender(() => this.ready.set(true));
  }

  protected async add(): Promise<void> {
    if (await this.install.ask()) this.messages.say(this.words.t('The app is being added. You find it with your other apps.'));
  }
}
