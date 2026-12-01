import { RenderMode, type ServerRoute } from '@angular/ssr';

/** Every page is made on the server, so its text can be read before any script has loaded. */
export const serverRoutes: ServerRoute[] = [{ path: '**', renderMode: RenderMode.Server }];
