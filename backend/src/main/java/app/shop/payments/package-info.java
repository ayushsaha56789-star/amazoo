/**
 * Paying online: UPI, cards, net banking and wallets, on the own page of a payment gateway (Razorpay), so that no
 * number of a card ever comes to this shop. An order paid online waits for its money and is confirmed when the gateway
 * has it. The gateway tells the shop by itself, and the shop asks it again about every payment that is not settled
 * yet: so neither an order nor its money is lost, not even when a phone dies in the middle. Money that comes for an
 * order that ended, or a second time, goes back by itself, and so do refunds of orders paid online: to the same card,
 * UPI or bank account. Cash on delivery stays as it is.
 */
@org.jspecify.annotations.NullMarked
package app.shop.payments;
