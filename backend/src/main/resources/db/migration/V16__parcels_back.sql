-- Parcels that were not delivered. The courier could not hand it over: refused at the door, nobody there to take it,
-- or an address the courier could not find. The courier brings the parcel back, and nothing is to be paid: the cash
-- is void, and the invoice made at packing stays, marked cancelled. When it is back, the staff open it and check each
-- thing: what is fine goes back on the shelf, and what is not is written down. Parcels that came back are counted for
-- each mobile number, so that the next order of a number whose parcels were refused before stands out.

alter table orders drop constraint orders_status_check;
alter table orders add constraint orders_status_check check (status in (
  'waiting', 'confirmed', 'lapsed',                  -- phase 3
  'packed', 'shipped', 'out', 'delivered',           -- the steps of the parcel
  'cancelled',                                       -- by the shopper or the shop, before it was handed over
  'returning', 'back'));                             -- not delivered: on its way back, and back in the shop and checked

-- Why it was not delivered, as the courier says, and who wrote it down; then who checked it when it was back. The
-- words are the shop's own: the shopper never reads them, so "other" needs them.
create table parcel_back (
  order_id   bigint primary key references orders on delete cascade,
  reason     text   not null check (reason in ('refused', 'away', 'address', 'other')),
  words      text   not null default '' check (length(words) <= 300),
  said_by    bigint references staff,
  said_at    timestamptz not null default now(),
  checked_by bigint references staff,
  checked_at timestamptz,
  damage     text   not null default '' check (length(damage) <= 300),       -- what was not fine, when it was checked
  check (reason <> 'other' or words <> ''),
  check (checked_at is not null or damage = '' and checked_by is null)
);

-- How many of each thing of the order were fine when it was checked, and went back on the shelf.
create table parcel_back_item (
  order_id bigint not null references parcel_back on delete cascade,
  position int    not null,                                                  -- of the thing in the order
  fine     int    not null check (fine between 0 and 99),
  primary key (order_id, position)
);
