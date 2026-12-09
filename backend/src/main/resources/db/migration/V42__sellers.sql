-- Sellers (phase 9). Somebody who signed in on the shop with their mobile number applies to sell on it, on /sell: the
-- name the shop shows, the business with its PAN and GSTIN, who to talk to, the address the courier picks up from, and
-- the bank account the money goes to. An owner reads the application on the Sellers page, and approves it, which makes
-- a row of seller (V1) for the products of the new seller and the account of a seller on the admin website, or refuses
-- it with a reason. An approved seller can be stopped, with a reason, which switches that account off. A mobile number,
-- a PAN and a GSTIN have one application at a time that is waiting or approved. The account number is kept locked with
-- the key of the server, so a stolen copy of the database does not show it; the pages show its last 4 digits.

-- The shop's own row of seller (min(id), Amazoo) stays as it is: it was never stopped, so it sells, and its products,
-- invoices and credit notes do not change.
alter table seller add column stopped_at timestamptz; -- when the owner stopped this seller; while empty, it sells

create table seller_application (
  id            bigint generated always as identity primary key,
  shown_name    text not null check (shown_name <> '' and char_length(shown_name) <= 60),
  business_name text not null check (business_name <> '' and char_length(business_name) <= 100),
  contact_name  text not null check (contact_name <> '' and char_length(contact_name) <= 80),
  mobile        text not null check (mobile ~ '^\+91[6-9][0-9]{9}$'),   -- confirmed by signing in with it
  email         text not null check (email <> '' and email = lower(email)), -- confirmed on the shop's account page
  pan           text not null check (pan ~ '^[A-Z]{3}[ABCFGHJLPT][A-Z][0-9]{4}[A-Z]$'),
  gstin         text not null check (gstin ~ '^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$'
                                     and substr(gstin, 3, 10) = pan),
  address       text not null check (address <> '' and char_length(address) <= 200),
  town          text not null check (town <> '' and char_length(town) <= 60),
  state         text not null check (state <> ''),
  pin           text not null check (pin ~ '^[1-9][0-9]{5}$'),
  holder        text not null check (holder <> '' and char_length(holder) <= 100),
  bank_account  bytea not null,                                         -- the account number, locked
  bank_last4    text not null check (bank_last4 ~ '^[0-9]{4}$'),
  ifsc          text not null check (ifsc ~ '^[A-Z]{4}0[A-Z0-9]{6}$'),
  status        text not null default 'waiting' check (status in ('waiting', 'approved', 'refused', 'stopped')),
  reason        text check (reason <> '' and char_length(reason) <= 500), -- why it was refused or stopped
  account_id    bigint references staff,                                -- the seller's account on the admin website
  seller_id     bigint unique references seller,                        -- the seller it made, once approved
  created_at    timestamptz not null default now(),
  decided_at    timestamptz,                                            -- approved or refused
  check ((status = 'waiting') = (decided_at is null)),
  check ((status in ('refused', 'stopped')) = (reason is not null)),
  check ((status in ('approved', 'stopped')) = (account_id is not null)),
  check ((status in ('approved', 'stopped')) = (seller_id is not null))
);

create unique index seller_application_mobile on seller_application (mobile) where status in ('waiting', 'approved');
create unique index seller_application_pan on seller_application (pan) where status in ('waiting', 'approved');
create unique index seller_application_gstin on seller_application (gstin) where status in ('waiting', 'approved');
create unique index seller_application_account on seller_application (account_id) where status = 'approved';
create index on seller_application (status, created_at);
create index on seller_application (mobile, created_at);

-- A seller's account does the work of a seller only: it sees its own seller page, and nothing of the shop's work.
insert into role (code, name, about, position) values
  ('seller', 'Seller', 'Only their own seller page. Made on the Sellers page, never on the Team page.', 7);
