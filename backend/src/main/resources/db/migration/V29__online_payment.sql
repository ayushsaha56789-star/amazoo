-- Paying online (phase 7): UPI, cards, net banking and wallets, on the own page of a payment gateway (Razorpay). The
-- shopper goes there from the checkout and comes back. The gateway also tells the shop by itself, and the shop asks it
-- again about every payment that is not settled yet: so an order or its money is never lost, not even when a phone dies
-- in the middle. Cash on delivery stays as it is.

-- An order paid online: "waiting" until the gateway has the money, then "paid"; "void" when it lapsed unpaid or was
-- cancelled (the money that went back is in refund).
alter table payment drop constraint payment_method_check;
alter table payment add constraint payment_method_check check (method in ('cash', 'online'));
alter table payment drop constraint payment_status_check;
alter table payment add constraint payment_status_check
  check (status in ('waiting', 'due', 'void', 'collected', 'paid'));

-- One try to pay an order: a link at the gateway, paid on the gateway's own page. A new try cancels the one before, so
-- an order is paid once; money that comes all the same goes back by itself.
create table pay_link (
  id         bigint generated always as identity primary key,
  order_id   bigint not null references orders on delete cascade,
  try        int    not null check (try between 1 and 50),
  gateway    text   not null check (gateway in ('razorpay', 'pretend')),
  link       text   unique check (link <> ''),               -- the gateway's number for it, once it is made
  url        text   check (url ~ '^https?://'),              -- where the shopper pays
  amount     numeric(12, 2) not null check (amount > 0),
  status     text   not null default 'new'
             check (status in ('new', 'open', 'paid', 'expired', 'cancelled', 'failed')),
  expires_at timestamptz not null,
  made_at    timestamptz not null default now(),
  asked_at   timestamptz,                                    -- when the shop last asked the gateway about it
  ask_at     timestamptz,                                    -- when it asks next; none once nothing can change
  unique (order_id, try),
  check ((status in ('new', 'failed')) = (link is null))
);

create index on pay_link (status, made_at) where status in ('new', 'open');
create index pay_link_ask on pay_link (ask_at) where ask_at is not null;

-- Money the gateway took for an order. "kept": for the order. Not kept: it came for an order that had ended, or a
-- second time, and goes back whole.
create table pay_in (
  id       bigint generated always as identity primary key,
  order_id bigint not null references orders,
  link_id  bigint references pay_link on delete set null,
  gateway  text   not null check (gateway in ('razorpay', 'pretend')),
  payment  text   not null unique check (payment <> ''),     -- the gateway's number, such as pay_...
  method   text   not null check (method <> ''),             -- upi, card, netbanking, wallet, emi, ...
  amount   numeric(12, 2) not null check (amount > 0),
  paid_at  timestamptz not null,
  kept     boolean not null,
  seen_at  timestamptz not null default now()
);

create index on pay_in (order_id);
create index on pay_in (paid_at);
-- An order keeps one payment at most: any other goes back.
create unique index pay_in_kept on pay_in (order_id) where kept;

-- Money back to the same card, UPI or bank account it was paid with, through the gateway: "pending" until the gateway
-- says it went, "sent" then, "failed" when it could not go and a person looks into it. "reference" is the shop's own
-- number of it, which the gateway also keeps, so that the same refund is never made twice.
alter table refund drop constraint refund_method_check;
alter table refund add constraint refund_method_check check (method in ('upi', 'bank', 'source'));
alter table refund add column status text not null default 'sent' check (status in ('pending', 'sent', 'failed'));
alter table refund add column pay_in_id bigint references pay_in;
alter table refund add column gateway_refund text unique check (gateway_refund <> '');
alter table refund add column sent_at timestamptz;
alter table refund add column asked_at timestamptz;              -- when the shop last sent it, or asked how it stands
alter table refund add column trouble text check (trouble <> '');  -- why it failed, for the person who looks into it
-- a failed refund that a person sent again: the new one, which counts in its place
alter table refund add column replaced_by bigint unique references refund;
alter table refund add constraint refund_source_check
  check ((method = 'source') = (pay_in_id is not null) and (method = 'source' or status = 'sent'));
alter table refund add constraint refund_replaced_check
  check (replaced_by is null or (status = 'failed' and replaced_by <> id));

create index on refund (status) where status <> 'sent';
create index on refund (pay_in_id) where pay_in_id is not null;

-- What the gateway told the shop by itself, by its own number: each is handled once, also when it comes again.
create table pay_event (
  id      text primary key check (id <> ''),
  kind    text not null,
  came_at timestamptz not null default now()
);

create index on pay_event (came_at);

-- The daily match with the gateway: what it took, gave back and paid into the bank on a day, next to what the shop has.
create table pay_day (
  day        date not null,
  gateway    text not null check (gateway in ('razorpay', 'pretend')),
  matched_at timestamptz not null default now(),
  payments   int  not null,
  paid       numeric(12, 2) not null,       -- taken by the gateway that day
  refunds    int  not null,
  refunded   numeric(12, 2) not null,       -- given back that day
  fees       numeric(12, 2) not null,       -- the gateway's fees with their tax, of what it paid into the bank that day
  settled    numeric(12, 2) not null,       -- paid into the bank that day
  open       int  not null,                 -- differences found, and not closed when the day was matched
  primary key (day, gateway)
);

-- A difference of the daily match: a payment or refund the gateway has and the shop not ("not_here"), or the other
-- way round ("not_there"), or of another amount. It stays open until a person closes it, with the reason.
create table pay_difference (
  id        bigint generated always as identity primary key,
  day       date not null,
  gateway   text not null check (gateway in ('razorpay', 'pretend')),
  what      text not null check (what <> ''),             -- the number of the payment or refund
  kind      text not null check (kind in ('not_here', 'not_there', 'amount')),
  order_id  bigint references orders on delete set null,
  shop      numeric(12, 2),
  theirs    numeric(12, 2),
  found_at  timestamptz not null default now(),
  closed_by bigint references staff,
  closed_at timestamptz,
  reason    text check (reason <> ''),
  unique (gateway, what, kind),
  check ((closed_at is null) = (reason is null))
);

create index on pay_difference (day) where closed_at is null;
