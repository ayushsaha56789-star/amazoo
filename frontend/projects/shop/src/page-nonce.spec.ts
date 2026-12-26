import { HOLDER, policy, withNonce } from './page-nonce';

/** A page as the server makes it, with these words inside the app. */
const page = (inside: string, head = '') =>
  `<html><head>${head}<script nonce="${HOLDER}">theme()</script><style nonce="${HOLDER}">p{}</style>` +
  `<link rel="stylesheet" href="styles.css" nonce="${HOLDER}" media="print" data-beasties-media="all">` +
  `<noscript><link rel="stylesheet" href="styles.css" nonce="${HOLDER}"></noscript></head>` +
  `<body><script type="text/javascript" id="ng-event-dispatch-contract" nonce="${HOLDER}">contract()</script>` +
  `<shop-root ngcspnonce="${HOLDER}" ng-version="22">${inside}</shop-root>` +
  `<script id="ng-state" type="application/json">{}</script><script nonce="${HOLDER}">styles()</script></body></html>`;

describe('the nonce of a page', () => {
  it('goes to the scripts, styles and links to styles around the app, and to the app for its own styles', () => {
    const html = withNonce(page('<p>Chai mug</p>'), 'N0nce+/==');

    expect(html).not.toContain(HOLDER);
    expect(html.match(/ nonce="N0nce\+\/=="/g)).toHaveLength(6);
    expect(html).toContain('<shop-root ngcspnonce="N0nce+/==" ng-version="22"><p>Chai mug</p></shop-root>');
  });

  it('never goes to a script inside the app, where the words of products and people are', () => {
    const words = `<p><script nonce="${HOLDER}">steal()</script>nonce="${HOLDER}"</p>`;

    expect(withNonce(page(words), 'N0nce')).toContain(`<shop-root ngcspnonce="N0nce" ng-version="22">${words}<`);
  });

  it('leaves the words around the app alone, as they make no tag', () => {
    const title = `<title>Mug nonce="${HOLDER}" &lt;script nonce="${HOLDER}"&gt;</title>`;

    expect(withNonce(page('', title), 'N0nce')).toContain(title);
  });

  it('leaves a page without the app as it is', () => {
    const html = `<html><body><script nonce="${HOLDER}">x()</script></body></html>`;

    expect(withNonce(html, 'N0nce')).toBe(html);
  });

  it('lets only the scripts of the shop run, and of those inside the page only the ones with the nonce', () => {
    expect(policy('N0nce')).toContain("default-src 'self'; script-src 'self' 'nonce-N0nce' 'wasm-unsafe-eval';");
    // WebAssembly, for the 3D models, but never eval() of a script nor a script without the nonce
    expect(policy('N0nce').split('; ').filter((rule) => rule.startsWith('script-src'))).toEqual([
      "script-src 'self' 'nonce-N0nce' 'wasm-unsafe-eval'",
    ]);
    expect(policy('N0nce')).toContain("frame-ancestors 'none'");
  });

  it('lets a 3D model read its own pictures in the browser, and nothing from elsewhere', () => {
    const rules = policy('N0nce').split('; ');

    expect(rules).toContain("img-src 'self' blob:");
    expect(rules).toContain("connect-src 'self' blob:");
    expect(policy('N0nce')).not.toMatch(/https?:|data:|\*/);
  });
});
