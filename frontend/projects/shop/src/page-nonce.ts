/**
 * What the build writes into the page (index.html, through the ngCspNonce of the app) as the nonce of every script and
 * style of its own. The server puts the nonce of each answer in its place.
 */
export const HOLDER = 'PAGE_NONCE';

/**
 * The start tag of a script, a style, a link to a file of styles (which the server loads later, so as to show the page
 * sooner) or the app. Words never hold one: a `<` in them is always written `&lt;`.
 */
const OWN = /<(?:script|style|link|shop-root)\b[^<>]*>/g;

/**
 * What a page may load and run (Content-Security-Policy): everything only from the shop itself, and of the scripts
 * inside the page only those with the nonce of this answer. A script that somebody got into the words of a page, such
 * as the name of a product or an address, therefore does not run. The pictures inside a 3D model are read from the
 * model in the browser itself (blob:), so pictures and what the page fetches may come from there too; and the code that
 * draws in 3D unpacks models with a little WebAssembly of its own, which 'wasm-unsafe-eval' lets run. That allows no
 * eval() of scripts: WebAssembly only comes from the shop's own files, as every script does.
 */
export function policy(nonce: string): string {
  return [
    "default-src 'self'",
    `script-src 'self' 'nonce-${nonce}' 'wasm-unsafe-eval'`,
    "img-src 'self' blob:",
    "connect-src 'self' blob:",
    // the styles of each part are in the page itself, and the server writes some into style="" too
    "style-src 'self' 'unsafe-inline'",
    "object-src 'none'",
    "base-uri 'self'",
    "form-action 'self'",
    "frame-ancestors 'none'",
  ].join('; ');
}

/**
 * Gives the scripts and styles of a page the nonce of this answer: those around the app, which the build and Angular
 * wrote, and never one inside the app, where the words of products and people are.
 */
export function withNonce(html: string, nonce: string): string {
  const open = html.indexOf('<shop-root');
  const close = html.lastIndexOf('</shop-root>');
  if (open < 0 || close < open) return html;
  const inside = html.indexOf('>', open) + 1;
  const own = (part: string) => part.replace(OWN, (tag) => tag.replaceAll(`="${HOLDER}"`, `="${nonce}"`));
  return own(html.slice(0, inside)) + html.slice(inside, close) + own(html.slice(close));
}
