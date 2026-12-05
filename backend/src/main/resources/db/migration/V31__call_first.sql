-- The call before packing. Once 2 parcels to a mobile number were refused at the door, the shop calls the shopper
-- before it packs their next order, and packs it only when they say yes; a no cancels the order, and the shopper gets
-- a text. Here is the yes: when it was said, and who called. Refused parcels are counted from parcel_back.

create table order_call (
  order_id bigint primary key references orders on delete cascade,
  yes_by   bigint references staff,
  yes_at   timestamptz not null default now()
);
