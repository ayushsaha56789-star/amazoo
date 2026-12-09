# Coupons

A coupon is a code, such as **DIWALI10**, that a shopper types in the cart or at the checkout. It takes money off the
things of one order. The staff make coupons on the admin website, on the page **Coupons**.

## Who does what

- Everybody who signs in to the admin website sees the coupons, their rules, and how many orders used each one.
- The owner, and the staff who may change prices, make coupons and stop them.
- Every coupon that is made or stopped goes into the log, with who did it.

## Making a coupon

- **Code**: 4 to 20 capital letters and digits. Small letters and spaces are fine when typing it: the shop keeps it in
  capitals, without spaces. A code is never used again, also after its coupon was stopped. One code is one discount,
  for ever.
- **It takes off**: either a percent of the things, a whole number from 1 to 50, or an amount in whole rupees. A
  percent may have **Up to**, the most it takes off one order, in whole rupees too.
- **The things cost at least**: in whole rupees, and the delivery does not count. With an amount off, this must be at
  least twice that amount.
- Amounts with paise, such as 49.50, are refused. "100.00" is fine: it is 100.
- **First day** and **Last day**: days in India. A coupon starts at midnight on its first day, or at once when that is
  today. It works until the end of its last day. Without a last day, it works until it is stopped.
- **Orders in all**: how many orders may use it. Leave it empty for no limit.
- **One order for each mobile number**: each mobile number may use it once.

## What shoppers see

- **Have a coupon code?** in the cart and at the checkout. A cart has one coupon, and a new code takes the place of the
  old one.
- When the coupon works, they see its rules and **You save ₹50**, and a line **Coupon DIWALI10 −₹50** in the total.
- When it cannot work yet, it stays in the cart and says why, such as "Add ₹51 more to use this coupon." It counts as
  soon as the cart is big enough.
- A wrong code is refused next to the box, with the reason. Reasons include: there is no such coupon, it was stopped,
  it ended, it has not started, or every order it may have was used.
- The confirmation after **Place order**, the order's page and the invoice all show the coupon and what it took off.

## The rules

- A coupon takes money off the things only, never off the delivery.
- It takes at most half of the things, whatever it says.
- **What a coupon takes off is always whole rupees, rounded down.** 10% of ₹1,299 is ₹129, not ₹129.90. Half of ₹999
  is ₹499. So the cash the courier collects has no paise because of a coupon. A coupon that would take off less than
  ₹1 takes nothing off.
- The cart, the checkout and the order show exactly what the shop takes off: the shop works it out once, on the server.
- **Free delivery** (from ₹499) counts the things before the coupon.
- **The cash limit** (₹5,000) counts what is paid at the door, after the coupon.
- An order uses its coupon while it holds it. That is while it waits for its code or its online payment, and from
  when it is confirmed until it is delivered. Three things give the use back: an order that runs out of time, an order
  that is cancelled, and a parcel that comes back undelivered. Things sent back after delivery do not give it back.
- For **one order for each mobile number**, a shopper who is signed in hears it at once. A guest hears it at
  **Place order**. The shopper can always remove the coupon and order without it.
- From one internet connection, at most 20 wrong codes an hour are looked at. That way, nobody finds codes by trying
  them one after another.
- An online payment can arrive after its order ran out of time. The order is then confirmed with its coupon, so, rarely,
  a coupon may be used by one order more than **Orders in all**.

## Stopping a coupon

- **Stop** asks first. From then on the coupon takes nothing off, also in the carts that already have it. The orders
  that had it keep what it took.
- A coupon is never changed or deleted. To change one, stop it and make a new one with another code.

## Orders, invoices and money back

- What the coupon takes off is shared among the things of the order, by what they cost. A paisa that is left over goes
  to the thing with the largest part of one. So each thing has a price that was paid for it. These shares may have
  paise, such as ₹33.34 of ₹100 off three things; together they come to the whole rupees the coupon took off.
- The invoice lists each thing at what was paid for it, after its part of the coupon, with the tax inside that amount.
  A note under the list says which coupon it was and what it took off.
- On the packing page of the admin, the staff see the coupon. The cash the courier collects is the amount after it.
- When things are sent back, the money back is what was paid for them, after their part of the coupon. For some of the
  things of a line, it is their share, never more than was paid. The credit note lists the same amounts. The coupon's
  use is not given back.
- Orders placed before coupons took off whole rupees keep what they took off, to the paisa: their pages, invoices and
  money back stay as they were.

## For the accountant, before the shop opens

- The shop treats a coupon as a discount shown on the invoice at the time of sale, so the GST is on the price after
  the coupon (section 15(3)(a) of the CGST Act). Please check this.
- Please check how coupons count for the turnover of the shop, and so for the GST threshold.
