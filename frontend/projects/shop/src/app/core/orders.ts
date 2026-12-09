import { inject, Service } from '@angular/core';
import type { CheckoutPage, OrderPage, Paying, Placed, PlaceOrder, ReturnAsk, Started } from 'ui';

import { API_BASE, Refused } from './api';
import { injectWords } from '../words/t';

const PATIENCE = 15_000;

/** The server said no to some of what was typed: a sentence for each box it is about, such as {pin: "…"}. */
export class Wrong extends Refused {
  constructor(
    status: number,
    message: string,
    readonly fields: Readonly<Record<string, string>>,
  ) {
    super(status, message);
  }
}

/**
 * Placing an order, the code that confirms it, and paying it online. Nothing is kept: the stock, the prices and the holds may have
 * changed since the last answer, so every question goes to the server. Only the browser asks.
 */
@Service()
export class Orders {
  private readonly words = injectWords();

  private readonly base = inject(API_BASE);

  /** The cart priced for a PIN code, with what the account knows; for no PIN code, the one of the shop. */
  checkout(pin: string): Promise<CheckoutPage> {
    return this.ask(`/api/shop/checkout${pin ? `?${new URLSearchParams({ pin })}` : ''}`);
  }

  /** The one button. The same key places the same order once, however often it is sent. */
  place(form: PlaceOrder): Promise<Placed> {
    return this.ask('/api/shop/orders', form);
  }

  /** Texts another code, once the wait is over; the answer says how long until the next one. */
  code(number: string): Promise<Placed> {
    return this.ask(`/api/shop/orders/${number}/code`, {});
  }

  confirm(number: string, code: string): Promise<Placed> {
    return this.ask(`/api/shop/orders/${number}/confirm`, { code });
  }

  /**
   * Where an order paid online is paid: the page of the payment company, which sends the shopper back to the order.
   * Asked again while a payment is open, the same page comes back.
   */
  pay(number: string): Promise<Started> {
    return this.ask(`/api/shop/orders/${number}/pay`, {});
  }

  /** How paying an order online stands: the server asks the payment company first, at most once in a few seconds. */
  paying(number: string): Promise<Paying> {
    return this.ask(`/api/shop/orders/${number}/paying`);
  }

  /** Cancels an order that is still in the shop; asked twice, it stays cancelled. */
  cancel(number: string): Promise<OrderPage> {
    return this.ask(`/api/shop/orders/${number}/cancel`, {});
  }

  /** Sends things of a delivered order back, and says where the money goes. Sent twice, it is one return. */
  giveBack(number: string, ask: ReturnAsk): Promise<OrderPage> {
    return this.ask(`/api/shop/orders/${number}/return`, ask);
  }

  /** Stops a return while no courier was asked to collect it yet; asked twice, it stays stopped. */
  keep(number: string): Promise<OrderPage> {
    return this.ask(`/api/shop/orders/${number}/return/withdraw`, {});
  }

  order(number: string): Promise<OrderPage> {
    return this.ask(`/api/shop/orders/${number}`);
  }

  /** The orders of this browser's account, or else of its guest: newest first. */
  mine(): Promise<OrderPage[]> {
    return this.ask('/api/shop/orders');
  }

  private async ask<T>(path: string, body?: unknown): Promise<T> {
    let response: Response;
    try {
      response = await fetch(this.base + path, {
        method: body === undefined ? 'GET' : 'POST',
        headers: { accept: 'application/json', ...(body === undefined ? {} : { 'content-type': 'application/json' }) },
        body: body === undefined ? undefined : JSON.stringify(body),
        cache: 'no-store',
        signal: AbortSignal.timeout(PATIENCE),
      });
    } catch {
      throw new Refused(0, this.words.t('We cannot reach the shop. Check your connection and try again.'));
    }
    if (response.ok) return response.json();
    const problem: { detail?: string; fields?: Record<string, string> } = await response.json().catch(() => ({}));
    throw new Wrong(response.status, problem.detail ? this.words.tx(problem.detail) : this.words.t('That did not work. Please try again.'), this.words.txEach(problem.fields ?? {}));
  }
}
