-- Orders, paid in cash at the door. "Place order" holds the things for 15 minutes, and the code texted to the phone
-- confirms the order. A signed-in shopper's number was confirmed when they signed in, so their order is confirmed at
-- once. An order that is not confirmed in time lapses, and what it held can be bought again.

-- A code says what it is for: signing in, or confirming an order. A code of one kind does not work for the other.
alter table phone_code add column purpose text not null default 'sign-in' check (purpose in ('sign-in', 'order'));

-- What an order holds, and later what it sold. "quantity" in stock is what is left to sell: a hold takes from it at
-- once, so two shoppers never both get the last one, and a release gives it back, once.
create table stock_hold (
  ref        uuid   not null,                                  -- the hold of one order
  variant_id bigint not null references product_variant,
  quantity   int    not null check (quantity > 0),
  state      text   not null default 'held' check (state in ('held', 'sold', 'released')),
  held_at    timestamptz not null default now(),
  changed_at timestamptz not null default now(),
  primary key (ref, variant_id)
);

create index on stock_hold (variant_id) where state = 'held';

create table orders (
  id           bigint generated always as identity primary key,
  number       bigint not null unique check (number between 100000000 and 999999999), -- the 9 digits a shopper sees
  key          uuid   not null,               -- sent with "Place order": the same key twice is one order
  owner        uuid   not null,               -- of the cart it came from, a guest's or an account's
  customer_id  bigint references customer,    -- the account, when the shopper was signed in
  phone        text   not null check (phone ~ '^\+91[6-9][0-9]{9}$'),
  name         text   not null check (name <> ''),
  house        text   not null check (house <> ''),           -- house or flat, and building
  area         text   not null default '',                    -- street, area, landmark
  city         text   not null check (city <> ''),
  state        text   not null check (state <> ''),
  pin          text   not null check (pin ~ '^[1-9][0-9]{5}$'),
  items        numeric(12, 2) not null check (items > 0),
  delivery     numeric(12, 2) not null check (delivery >= 0),
  total        numeric(12, 2) not null check (total = items + delivery),
  currency     text   not null default 'INR' check (currency = 'INR'),
  arrives_on   date   not null,
  status       text   not null default 'waiting' check (status in ('waiting', 'confirmed', 'lapsed')),
  hold         uuid   not null unique default gen_random_uuid(), -- what it holds in the stock
  until        timestamptz not null,          -- a waiting order lapses then
  placed_at    timestamptz not null default now(),
  confirmed_at timestamptz,
  unique (owner, key)
);

create index on orders (owner, placed_at desc);
create index on orders (customer_id, placed_at desc);
create index on orders (phone, placed_at desc);
create index on orders (until) where status = 'waiting';

-- The things of an order as they were bought: names, sizes and prices do not change when the shop changes them later.
create table order_item (
  order_id   bigint not null references orders on delete cascade,
  position   int    not null,
  variant_id bigint not null references product_variant,
  slug       text   not null,                 -- of the product, to link to it
  name       text   not null,
  colour     text   not null default '',
  size       text   not null default '',
  sku        text   not null,
  quantity   int    not null check (quantity between 1 and 99),
  price      numeric(12, 2) not null check (price > 0), -- each, as it was when the order was placed
  primary key (order_id, position)
);

create index on order_item (variant_id);

-- Every step of an order, with its time: placed, confirmed, lapsed; later packed, shipped, delivered.
create table order_status_history (
  id       bigint generated always as identity primary key,
  order_id bigint not null references orders on delete cascade,
  status   text   not null,
  at       timestamptz not null default now()
);

create index on order_status_history (order_id, at);

-- How an order is paid. Today always cash at the door: "waiting" while the order waits for its code, "due" once it is
-- confirmed, "void" when it lapsed. What the courier collected comes in phase 4, paying online in phase 7.
create table payment (
  id         bigint generated always as identity primary key,
  order_id   bigint not null unique references orders on delete cascade,
  method     text   not null default 'cash' check (method in ('cash')),
  status     text   not null default 'waiting' check (status in ('waiting', 'due', 'void')),
  amount     numeric(12, 2) not null check (amount > 0),
  currency   text   not null default 'INR' check (currency = 'INR'),
  changed_at timestamptz not null default now()
);
