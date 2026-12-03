-- Shoppers who signed in with a code sent to their phone. The phone number is the account; there is no password. A
-- guest who signs in keeps what they had put in the cart and the wishlist: it joins what the account had.

create table customer (
  id         bigint generated always as identity primary key,
  phone      text not null unique check (phone ~ '^\+91[6-9][0-9]{9}$'),
  owner      uuid not null unique default gen_random_uuid(), -- of the cart and the wishlist; it never leaves the server
  created_at timestamptz not null default now(),
  seen_at    timestamptz not null default now()               -- the last sign-in
);

-- What a customer was told when they gave their number, word for word.
create table consent (
  id          bigint generated always as identity primary key,
  customer_id bigint not null references customer on delete cascade,
  purpose     text not null,
  wording     text not null,
  given_at    timestamptz not null default now()
);

create index on consent (customer_id);

-- The codes sent by text, kept for a day for the limits. Only their hashes: the code itself is only in the text.
create table phone_code (
  id      bigint generated always as identity primary key,
  phone   text not null,
  hash    text not null,
  asker   text not null,                 -- a hash of where the request came from; the address cannot be read back
  sent_at timestamptz not null default now(),
  until   timestamptz not null,
  tries   int  not null default 0,       -- wrong codes typed while it was good
  used_at timestamptz                    -- signed in with it, or with another code of the same phone
);

create index on phone_code (phone, sent_at);
create index on phone_code (sent_at);

-- A signed-in browser. Its cookie holds a long random token, the database only the hash of it.
create table customer_session (
  hash        text primary key,
  customer_id bigint not null references customer on delete cascade,
  created_at  timestamptz not null default now(),
  seen_at     timestamptz not null default now(),
  until       timestamptz not null
);

create index on customer_session (customer_id);
create index on customer_session (until);
