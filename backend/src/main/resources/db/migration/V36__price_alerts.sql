-- "Tell me when the price comes down": one text, once, to the number of an account, when a thing costs no more than the
-- shopper said, without delivery, and can be bought. As with "Tell me when it is back" (V8), each row keeps what the
-- shopper agreed to, word for word, to which number and when. A new price for the same thing stops the old row and
-- starts a new one, so that every yes stays on record as it was given.

create table price_alert (
  id          bigint generated always as identity primary key,
  customer_id bigint not null references customer on delete cascade,
  variant_id  bigint not null references product_variant on delete cascade,
  phone       text   not null check (phone ~ '^\+91[6-9][0-9]{9}$'), -- where the text goes: the number of the account
  at_most     numeric(12, 2) not null check (at_most > 0),            -- the price waited for, without delivery
  price_then  numeric(12, 2) not null check (price_then > at_most),   -- what it cost when they asked
  wording     text   not null check (wording <> ''),                  -- what the shopper agreed to, word for word
  asked_at    timestamptz not null default now(),
  sent_at     timestamptz,                                             -- the one text is in the outbox
  stopped_at  timestamptz                                              -- stopped, or another price asked for
);

-- one waiting alert of one account for one thing
create unique index price_alert_waiting on price_alert (customer_id, variant_id)
  where sent_at is null and stopped_at is null;
create index on price_alert (customer_id);
-- every new price looks for the alerts that wait for its thing
create index price_alert_waiting_for on price_alert (variant_id) where sent_at is null and stopped_at is null;
