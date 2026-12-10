-- What the shop pays other sellers, and what it keeps (phase 9). Once the days to send a thing back are over, what a
-- seller sold is theirs: the shop keeps its commission, with the tax on it, takes the taxes the law asks a marketplace
-- to collect (TCS, GST section 52) and to deduct (TDS, Income Tax section 194-O), and pays the rest into the seller's
-- bank account. Each payout has a statement, and an invoice of the shop for its commission.
--
-- No figure is in the repository: the commission of a department, the TCS and TDS rates and the GST on the commission
-- are empty until the owner writes them on the admin website, as the accountant confirms them. Until the TCS and TDS
-- rates are written, no payout is made.
insert into shop_setting (key, value) values
  ('marketplace.tcs', ''),            -- percent of the value without GST, collected under GST section 52
  ('marketplace.tds', ''),            -- percent of the value without GST, deducted under Income Tax section 194-O
  ('marketplace.commission-gst', ''); -- percent of GST on the commission, once the shop has a GSTIN

-- A commission of its own for a department; the others take the commission of the Shop details page.
create table department_commission (
  category_id bigint primary key references category on delete cascade,
  percent     numeric(5, 2) not null check (percent >= 0 and percent < 100),
  changed_at  timestamptz not null default now()
);

-- The last serial number of the shop's commission invoices in each financial year, as for the invoices of orders.
create table payout_year (
  year text primary key check (year ~ '^[0-9]{2}-[0-9]{2}$'),
  last int  not null check (last > 0)
);

-- One payout to a seller: what they sold, what the shop keeps, the taxes, and what goes into their bank account. The
-- rates are written as they were on the day the payout was made. "due" until somebody who looks after the money says
-- it was paid, with the bank's number for the payment (UTR). Kept for as long as the tax laws ask.
create table payout (
  id              bigint generated always as identity primary key,
  seller_id       bigint not null references seller,
  number          text   not null unique check (length(number) <= 16 and number ~ '^[A-Z0-9/-]+$'), -- of the invoice
  year            text   not null references payout_year,
  serial          int    not null check (serial > 0),
  sales           numeric(12, 2) not null check (sales > 0),        -- what shoppers paid for the seller's things
  taxable         numeric(12, 2) not null check (taxable > 0),      -- the same without GST
  commission      numeric(12, 2) not null check (commission >= 0),
  commission_gst  numeric(12, 2) not null check (commission_gst >= 0),
  gst_rate        numeric(5, 2)  check (gst_rate >= 0 and gst_rate < 100), -- empty when the shop had no GSTIN
  tcs_rate        numeric(5, 2)  not null check (tcs_rate >= 0 and tcs_rate < 100),
  tcs             numeric(12, 2) not null check (tcs >= 0),
  tds_rate        numeric(5, 2)  not null check (tds_rate >= 0 and tds_rate < 100),
  tds             numeric(12, 2) not null check (tds >= 0),
  amount          numeric(12, 2) not null check (amount > 0),
  check (amount = sales - commission - commission_gst - tcs - tds),
  -- the shop, as its invoice names it on that day
  shop_name       text   not null check (shop_name <> ''),
  shop_address    text   not null default '',
  shop_gstin      text   not null default '' check (shop_gstin ~ '^([0-9]{2}[0-9A-Z]{13})?$'),
  status          text   not null default 'due' check (status in ('due', 'paid')),
  made_by         bigint references staff,
  made_at         timestamptz not null default now(),
  paid_by         bigint references staff,
  paid_at         timestamptz,
  reference       text   unique check (reference ~ '^[A-Z0-9]{6,35}$'),
  check ((status = 'paid') = (paid_at is not null) and (paid_at is null) = (reference is null)),
  unique (year, serial)
);

create index on payout (seller_id, made_at desc);
create index on payout (status, made_at);

-- The things of a payout: each thing of an order is paid once, for what the shopper kept.
create table payout_line (
  payout_id  bigint not null references payout,
  order_id   bigint not null,
  position   int    not null,
  quantity   int    not null check (quantity between 1 and 99),   -- kept: bought, less what came back
  sold       numeric(12, 2) not null check (sold > 0),            -- what the shopper paid for them, coupon taken off
  taxable    numeric(12, 2) not null check (taxable > 0),
  percent    numeric(5, 2)  not null check (percent >= 0 and percent < 100),
  commission numeric(12, 2) not null check (commission >= 0),
  primary key (order_id, position),
  foreign key (order_id, position) references order_item (order_id, position)
);

create index on payout_line (payout_id);
