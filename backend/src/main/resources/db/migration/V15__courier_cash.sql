-- The cash of the parcels. The courier collects it at the door and pays it into the shop's bank later, with a list of
-- the parcels it is for. Each parcel's cash is matched with that list: what was expected, what came, and what is still
-- open. A parcel whose cash is late, or came short or too much, stays on the "missing" list until somebody who looks
-- after the money closes the difference, with the reason. So for every delivered order:
--   expected (its payment) = received (from the courier) + closed (by a person) + still open.

-- A payment from a courier into the shop's bank. The parcels of its list add up to its amount.
create table courier_payment (
  id        bigint generated always as identity primary key,
  courier   text   not null check (courier <> '' and length(courier) <= 60),
  reference text   not null unique check (reference ~ '^[A-Z0-9]{6,35}$'),  -- the bank's number for it (UTR)
  paid_on   date   not null,                                               -- the day it came into the bank
  amount    numeric(12, 2) not null check (amount > 0),
  made_by   bigint references staff,                                        -- who wrote it down
  made_at   timestamptz not null default now()
);

create index on courier_payment (paid_on desc, id desc);

-- The cash of one parcel in a payment, as the courier's list says. A courier that paid too little may pay the rest
-- later, so a parcel can be in more than one payment, once in each.
create table cash_collection (
  payment_id bigint not null references courier_payment,
  order_id   bigint not null references orders,
  amount     numeric(12, 2) not null check (amount > 0),
  primary key (payment_id, order_id)
);

create index on cash_collection (order_id);

-- A difference closed by a person, with why: cash the courier will not pay, or paid another way. "amount" is what was
-- still open then: below zero when the courier paid too much.
create table cash_closing (
  id        bigint generated always as identity primary key,
  order_id  bigint not null references orders,
  amount    numeric(12, 2) not null check (amount <> 0),
  reason    text   not null check (reason <> '' and length(reason) <= 300),
  closed_by bigint references staff,
  closed_at timestamptz not null default now()
);

create index on cash_closing (order_id);

-- The courier's list names a parcel by the courier's number for it, written in capitals or not.
create index on shipment (upper(tracking));
