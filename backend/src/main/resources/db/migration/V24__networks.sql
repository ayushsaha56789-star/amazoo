-- Where codes and waiting orders came from, so that nobody can ask for codes from one network after the other, nor
-- keep things held in the stock with orders that are never confirmed. Like the asker of a code, each is a hash made
-- with a secret of the server: the address cannot be read back from it.
alter table phone_code
  add column wide    text,                           -- a hash of the networks around the one that asked
  add column sent_to text,                           -- a hash of the email address a code went to
  add column laptop  boolean not null default false; -- asked by the laptop that runs the shop: no limit counts it

create index on phone_code (sent_to, sent_at) where sent_to is not null;

-- Kept only while an order waits for its code: confirming it, or its lapsing, clears them.
alter table orders
  add column asker text,
  add column wide  text;

create index on orders (wide) where status = 'waiting';
