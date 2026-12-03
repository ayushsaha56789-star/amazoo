-- "Tell me when it is back": one text, once, to the number of an account, when a thing that is sold out can be bought
-- again. Each row keeps what the shopper agreed to, word for word, to which number and when. Price alerts (phase 8)
-- follow the same rules.

create table alert_request (
  id          bigint generated always as identity primary key,
  customer_id bigint not null references customer on delete cascade,
  variant_id  bigint not null references product_variant on delete cascade,
  phone       text   not null check (phone ~ '^\+91[6-9][0-9]{9}$'), -- where the text goes: the number of the account
  wording     text   not null check (wording <> ''),                 -- what the shopper agreed to, word for word
  asked_at    timestamptz not null default now(),
  sent_at     timestamptz,                                            -- the one text is in the outbox
  stopped_at  timestamptz                                             -- the shopper said stop before that
);

-- one waiting alert of one account for one thing
create unique index alert_request_waiting on alert_request (customer_id, variant_id)
  where sent_at is null and stopped_at is null;
create index on alert_request (customer_id);
create index on alert_request (variant_id);
