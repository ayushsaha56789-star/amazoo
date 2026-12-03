-- Returns. Within 7 days of delivery a shopper sends back things that are unused and in their box, without writing to
-- anyone: they choose the things, may say why, and say where the money goes, a UPI ID or a bank account, before they
-- confirm. The shop has the parcel collected, checks what comes back, puts it back on the shelf and sends the money.
-- One return for each order; one that its shopper withdrew before the pickup does not count.

create table return_request (
  id              bigint generated always as identity primary key,
  order_id        bigint not null references orders on delete cascade,
  status          text   not null default 'asked' check (status in (
                    'asked',        -- by the shopper, who got a text at once
                    'collecting',   -- a courier was asked to collect it
                    'received',     -- back in the shop, checked and good: back on the shelf, the money is due
                    'refunded',     -- the money was sent
                    'refused',      -- not taken back, with a reason the shopper reads
                    'withdrawn')),  -- by the shopper, before the pickup
  reason          text   not null default '' check (reason in ('', 'damaged', 'wrong', 'different', 'fit', 'mind', 'other')),
  words           text   not null default '' check (length(words) <= 300),
  amount          numeric(12, 2) not null check (amount > 0),                -- what the things cost: the money back
  delivery        numeric(12, 2) not null default 0 check (delivery >= 0),   -- the delivery too, when the mistake was ours
  -- Where the money goes. The whole number is kept only until the money is sent, or the return ends without it;
  -- "sent_to" is all that stays, and all that texts and the log ever say: "UPI ID as***@okaxis".
  refund_to       text   not null check (refund_to in ('upi', 'bank')),
  upi             text   check (upi ~ '^[a-z0-9][a-z0-9._-]{1,99}@[a-z][a-z0-9]{1,63}$'),
  account         text   check (account ~ '^[0-9]{9,18}$'),
  ifsc            text   check (ifsc ~ '^[A-Z]{4}0[A-Z0-9]{6}$'),
  holder          text   check (holder <> '' and length(holder) <= 100),
  sent_to         text   not null check (sent_to <> ''),
  -- the courier who collects it, as with a parcel on its way out
  pickup_courier  text   check (pickup_courier <> '' and length(pickup_courier) <= 60),
  pickup_tracking text   check (pickup_tracking ~ '^[A-Za-z0-9-]{4,40}$'),
  pickup_link     text   check (pickup_link ~ '^https://[^\s]+$' and length(pickup_link) <= 300),
  refuse_reason   text   not null default '' check (length(refuse_reason) <= 300),
  asked_at        timestamptz not null default now(),
  pickup_at       timestamptz,
  received_at     timestamptz,
  closed_at       timestamptz,                                               -- refunded, refused or withdrawn
  check (case
    when status in ('refunded', 'refused', 'withdrawn')
      then upi is null and account is null and ifsc is null and holder is null and closed_at is not null
    when refund_to = 'upi' then upi is not null and account is null and ifsc is null and holder is null
    else upi is null and account is not null and ifsc is not null and holder is not null end),
  check ((status = 'refused') = (refuse_reason <> '')),
  check ((pickup_at is null) = (pickup_courier is null) and (pickup_courier is null) = (pickup_tracking is null)),
  check (status not in ('collecting', 'received', 'refunded') or pickup_at is not null),
  check ((status in ('received', 'refunded')) = (received_at is not null)),
  unique (pickup_courier, pickup_tracking)                                    -- one number is one parcel
);

create unique index on return_request (order_id) where status <> 'withdrawn';
create index on return_request (status, asked_at);

-- What comes back: which things of the order, and how many of each.
create table return_item (
  return_id bigint not null references return_request on delete cascade,
  position  int    not null,                                                 -- of the thing in the order
  quantity  int    not null check (quantity between 1 and 99),
  primary key (return_id, position)
);

-- Money sent back to a shopper, and who sent it. Today always for a return of a parcel paid in cash; refunds to an
-- online payment come in phase 7.
create table refund (
  id        bigint generated always as identity primary key,
  order_id  bigint not null references orders,
  return_id bigint unique references return_request,
  amount    numeric(12, 2) not null check (amount > 0),
  currency  text   not null default 'INR' check (currency = 'INR'),
  method    text   not null check (method in ('upi', 'bank')),
  sent_to   text   not null check (sent_to <> ''),
  reference text   not null unique check (reference ~ '^[A-Z0-9]{6,35}$'),  -- the bank's number for the payment (UTR)
  made_by   bigint references staff,
  made_at   timestamptz not null default now()
);

create index on refund (order_id);

-- Who sends the money back, and later matches the cash from the courier. They see where the money goes.
insert into role (code, name, about, position) values
  ('money', 'Money', 'Refunds to shoppers, with their UPI IDs and bank accounts, and the cash from the courier.', 5);
