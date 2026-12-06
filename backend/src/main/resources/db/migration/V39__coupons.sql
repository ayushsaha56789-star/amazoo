-- Coupons (phase 8). A shopper types a code in the cart, and it takes money off the things of one order: a percent,
-- up to an amount if the shop likes, or an amount. A coupon may ask for things of at least an amount, start on a later
-- day, end on a day, go to a number of orders in all, and go to one order of each mobile number. It takes at most half
-- of the things off, and never the delivery. A person of the shop who may change prices makes one; a coupon is never
-- changed or deleted, only stopped, so an order, its invoice and its returns always say what it was: one code is one
-- discount, for ever.

create table coupon (
  id         bigint generated always as identity primary key,
  code       text   not null unique check (code ~ '^[A-Z0-9]{4,20}$'),
  percent    int    check (percent between 1 and 50),
  flat       numeric(12, 2) check (flat > 0),                    -- an amount off
  most       numeric(12, 2) check (most > 0),                    -- what a percent takes off at most, if anything
  min_items  numeric(12, 2) not null default 0 check (min_items >= 0), -- the things cost at least this
  starts_at  timestamptz not null default now(),
  ends_at    timestamptz,                                         -- none: until it is stopped
  uses       int    check (uses > 0),                             -- orders in all; none: as many as come
  once       boolean not null default true,                       -- one order of each mobile number
  stopped_at timestamptz,
  made_at    timestamptz not null default now(),
  check ((percent is null) <> (flat is null)),
  check (most is null or percent is not null),
  check (flat is null or min_items >= 2 * flat),                  -- at most half off
  check (ends_at is null or ends_at > starts_at)
);

-- The coupon a cart has, typed by its shopper. It goes with the cart when a guest signs in.
alter table cart add column coupon text references coupon (code);

-- What a coupon took off an order, and off each of its things: the discount of the order is shared out over its things
-- by what they cost, to the paisa, so an invoice and a return say what each thing really cost. The total is what is
-- paid: the things, less the discount, and the delivery.
alter table orders add column coupon text references coupon (code);
alter table orders add column discount numeric(12, 2) not null default 0;
alter table orders add constraint orders_discount_check check (discount >= 0 and discount < items);
alter table orders add constraint orders_coupon_check check ((coupon is null) = (discount = 0));

-- The check of the total had no name of its own, so it is found by what it says.
do $$
declare
  sum_check text;
begin
  select conname into strict sum_check
    from pg_constraint
   where conrelid = 'orders'::regclass and contype = 'c'
     and pg_get_constraintdef(oid) like '%total = (items + delivery)%';
  execute format('alter table orders drop constraint %I', sum_check);
end $$;

alter table orders add constraint orders_total_check check (total = items - discount + delivery);

create index on orders (coupon) where coupon is not null;

alter table order_item add column discount numeric(12, 2) not null default 0;
alter table order_item add constraint order_item_discount_check check (discount >= 0 and discount <= price * quantity);
