-- Paying online at the checkout (phase 7B). The shopper picks it before "Place order"; the order then waits for its
-- money, which confirms it. Cash on delivery stays as it is.

-- When the shop knew that the mobile number of an order is the shopper's own: they typed the code texted to it, or
-- were signed in with it when they placed the order. Money confirms an order only once its number was checked, so that
-- an order with a mistyped number never shows in a stranger's account. Orders confirmed before had their number
-- checked when they were confirmed.
alter table orders add column checked_at timestamptz;
update orders set checked_at = confirmed_at where confirmed_at is not null;

-- From now on a payment that was paid online stays "paid" when its order is cancelled or not delivered: what goes back
-- is in refund, with its order, as for money that came late or twice. "void" stays for an order that lapsed unpaid.
