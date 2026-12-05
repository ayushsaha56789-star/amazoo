/**
 * Where a tab remembers that it went to the page of the payment company for an order, so that the page it comes back
 * to checks the payment at once. Kept in this tab only, and only for a while.
 */
const WENT = 'paying';
const STALE = 30 * 60_000;

/** Sends this tab to the page of the payment company, remembering for which order. */
export function goPay(document: Document, number: string, url: string): void {
  try {
    sessionStorage.setItem(WENT, JSON.stringify({ number, at: Date.now() }));
  } catch {
    // a private window may keep nothing: the order's page then shows the order as it is
  }
  document.location.assign(url);
}

/** The order this tab went to pay lately, such as 123-456-789, if it did; it stays remembered. */
export function wentToPay(): string | null {
  try {
    const went: unknown = JSON.parse(sessionStorage.getItem(WENT) ?? 'null');
    if (!went || typeof went !== 'object') return null;
    const { number, at } = went as Record<string, unknown>;
    return typeof number === 'string' && typeof at === 'number' && Date.now() - at < STALE ? number : null;
  } catch {
    return null;
  }
}

/**
 * Whether this tab is back from paying this order: said only once, so that only the first page the shopper comes back
 * to checks the payment.
 */
export function backFromPaying(number: string): boolean {
  const went = wentToPay();
  try {
    sessionStorage.removeItem(WENT);
  } catch {
    // nothing to forget
  }
  // the shop writes a number with dashes, and takes it without them too
  return went !== null && went.replace(/-/g, '') === number.replace(/-/g, '');
}
