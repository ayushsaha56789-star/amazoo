-- What shoppers keep for later with the heart. A guest's wishlist is kept under the same cookie as the guest's cart;
-- signing in with a phone code comes later in phase 2 and joins it to the account.

create table wishlist (
  owner      uuid primary key,
  version    int  not null default 0,                     -- one more with every change: tabs see which list is newer
  created_at timestamptz not null default now(),
  changed_at timestamptz not null default now()
);

-- One product in one colour is saved once. The size is '' while it is still to be chosen, and for a thing that comes
-- in one size only.
create table wish (
  owner      uuid   not null references wishlist on delete cascade,
  product_id bigint not null references product on delete cascade,
  colour     text   not null,
  size       text   not null default '',
  price      numeric(12, 2) not null check (price > 0),   -- when it was saved: "₹100 less than when you saved it"
  saved_at   timestamptz not null default now(),
  removed_at timestamptz,                                 -- taken out: kept ten minutes, so Undo brings back day and price
  primary key (owner, product_id, colour)
);

-- Every change carries a key of its own, so the same change arriving twice counts once.
create table wishlist_change (
  owner uuid not null references wishlist on delete cascade,
  key   uuid not null,
  at    timestamptz not null default now(),
  primary key (owner, key)
);
