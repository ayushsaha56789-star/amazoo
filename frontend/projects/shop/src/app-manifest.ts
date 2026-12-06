/** The colour of the page, as index.html gives it to the browser: the app opens on it, before its first page is drawn. */
const PAPER = '#f7f3ec';

/**
 * What a phone or computer needs to keep the shop as an app of its own (its "web app manifest"): the name under its
 * icon, the icons, and that it opens in a window of its own, without the bar of the browser, at the shop's first page.
 * The name is the shop's own, as the staff set it, so the server makes this for every request (server.ts).
 */
export function manifest(name: string) {
  return {
    id: '/',
    name,
    short_name: name,
    lang: 'en-IN',
    dir: 'ltr',
    start_url: '/',
    scope: '/',
    display: 'standalone',
    background_color: PAPER,
    theme_color: PAPER,
    categories: ['shopping'],
    icons: [
      { src: '/icon-192.png', sizes: '192x192', type: 'image/png', purpose: 'any' },
      { src: '/icon-512.png', sizes: '512x512', type: 'image/png', purpose: 'any' },
      // the colour to every edge and the bag in the middle, so that a phone may cut it to a circle or its own shape
      { src: '/icon-maskable.png', sizes: '512x512', type: 'image/png', purpose: 'maskable' },
    ],
  };
}
