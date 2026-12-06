import {
  type ApplicationConfig,
  ErrorHandler,
  inject,
  provideAppInitializer,
  provideBrowserGlobalErrorListeners,
} from '@angular/core';
import { provideClientHydration, withEventReplay } from '@angular/platform-browser';
import {
  provideRouter,
  withComponentInputBinding,
  withNavigationErrorHandler,
  withViewTransitions,
} from '@angular/router';

import { routes } from './app.routes';
import { Install } from './core/install';
import { ShopErrors } from './core/page-errors';
import { Pages } from './core/pages';
import { Shop } from './core/shop';

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    { provide: ErrorHandler, useExisting: ShopErrors },
    provideClientHydration(withEventReplay()),
    provideRouter(
      routes,
      withComponentInputBinding(),
      withViewTransitions({
        skipInitialTransition: true,
        onViewTransitionCreated: (info) => inject(Pages).begin(info),
      }),
      withNavigationErrorHandler((error) => inject(Pages).trouble(error)),
    ),
    provideAppInitializer(() => inject(Shop).start()),
    provideAppInitializer(() => inject(Install).start()),
  ],
};
