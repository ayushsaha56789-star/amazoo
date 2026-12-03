-- After the order. A confirmed order is packed, handed to the courier, out for delivery and delivered, one step after
-- the other and never back. Until it is handed over, the shopper can cancel it with one button and the staff can
-- cancel it with a reason; what it sold can then be bought again. Every step is written down with its time.

alter table orders drop constraint orders_status_check;
alter table orders add constraint orders_status_check check (status in (
  'waiting', 'confirmed', 'lapsed',                  -- phase 3
  'packed', 'shipped', 'out', 'delivered',           -- the steps of the parcel
  'cancelled'));                                     -- by the shopper or the shop, before it was handed over

-- Who cancelled, and why. The shopper's reason may stay empty; the shop always says why, and the shopper reads it.
alter table orders add column cancelled_by text check (cancelled_by in ('shopper', 'shop'));
alter table orders add column cancel_reason text not null default '';
alter table orders add constraint orders_cancelled_check check ((status = 'cancelled') = (cancelled_by is not null));

-- The lists of the admin website: the oldest order of a step first.
create index on orders (status, confirmed_at);

-- The parcel with the courier: whose it is now, its number with that courier and the page where it can be followed.
create table shipment (
  order_id  bigint primary key references orders on delete cascade,
  courier   text not null check (courier <> '' and length(courier) <= 60),
  tracking  text not null check (tracking ~ '^[A-Za-z0-9-]{4,40}$'),
  link      text check (link ~ '^https://[^\s]+$' and length(link) <= 300),
  handed_at timestamptz not null default now(),
  unique (courier, tracking)                       -- one number is one parcel
);

-- Cash: "collected" by the courier at the door. What the courier then pays the shop is matched later in phase 4.
alter table payment drop constraint payment_status_check;
alter table payment add constraint payment_status_check check (status in ('waiting', 'due', 'void', 'collected'));

-- Who packs the orders and hands them over. They see the orders, with the names, numbers and addresses on them.
insert into role (code, name, about, position) values
  ('packing', 'Packing', 'Orders: packing them, handing them to the courier, and marking them delivered or cancelled.', 4);
