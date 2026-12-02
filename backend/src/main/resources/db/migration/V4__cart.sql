-- What shoppers have put in their carts. A guest is known by a random number in a cookie of the browser; signing in
-- with a phone code comes later in phase 2 and joins the carts.

create table cart (
  owner      uuid primary key,
  version    int  not null default 0,                     -- one more with every change: tabs see which cart is newer
  created_at timestamptz not null default now(),
  changed_at timestamptz not null default now()
);

create table cart_line (
  owner      uuid   not null references cart on delete cascade,
  variant_id bigint not null references product_variant on delete cascade,
  quantity   int    not null check (quantity between 0 and 99), -- 0: taken out, kept a while so Undo can bring it back
  price      numeric(12, 2) not null check (price > 0),          -- when it was put in: "100 less than when you added it"
  added_at   timestamptz not null default now(),
  changed_at timestamptz not null default now(),
  primary key (owner, variant_id)
);

-- Every change carries a key of its own, so the same change arriving twice counts once.
create table cart_change (
  owner uuid not null references cart on delete cascade,
  key   uuid not null,
  at    timestamptz not null default now(),
  primary key (owner, key)
);
