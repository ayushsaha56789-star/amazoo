import { isPlatformBrowser } from '@angular/common';
import { DOCUMENT, inject, PLATFORM_ID, Service, signal } from '@angular/core';

/** What a browser that can keep the shop as an app from a button of the page sends, once a page has loaded. */
interface InstallPrompt extends Event {
  prompt(): Promise<void>;
  readonly userChoice: Promise<{ outcome: 'accepted' | 'dismissed' }>;
}

/**
 * Keeping the shop as an app on a phone or computer. Chrome and Edge say when it can be done from a button of the page;
 * the shop keeps that for its own button on the page "Get the app", instead of the bar the browser would put over the
 * shop. Safari has no such button: there it is done from the browser's own menu, as that page says.
 */
@Service()
export class Install {
  private readonly browser = isPlatformBrowser(inject(PLATFORM_ID));
  private readonly window = inject(DOCUMENT).defaultView;

  private offer: InstallPrompt | null = null;

  /** The browser keeps the shop as an app when the person presses the shop's own button. */
  readonly offered = signal(false);
  /** The shop is open in its app, not in the browser. */
  readonly inApp = signal(false);
  /** The app was added while the shop was open. */
  readonly added = signal(false);

  start(): void {
    const w = this.window;
    if (!this.browser || !w) return;
    const standalone = (w.navigator as Navigator & { standalone?: boolean }).standalone === true;
    this.inApp.set(standalone || w.matchMedia('(display-mode: standalone)').matches);
    w.addEventListener('beforeinstallprompt', (event) => {
      event.preventDefault();
      this.offer = event as InstallPrompt;
      this.offered.set(true);
    });
    w.addEventListener('appinstalled', () => {
      this.offer = null;
      this.offered.set(false);
      this.added.set(true);
    });
  }

  /** Asks the browser to add the app, at a press of the person; true when they said yes. */
  async ask(): Promise<boolean> {
    const offer = this.offer;
    if (!offer) return false;
    // the browser asks only once with the same offer, and makes a new one on a later page if the person said no
    this.offer = null;
    this.offered.set(false);
    try {
      await offer.prompt();
      return (await offer.userChoice).outcome === 'accepted';
    } catch {
      return false;
    }
  }
}
