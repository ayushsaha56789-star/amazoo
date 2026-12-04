-- What went wrong on the server, so that the owners hear of it before a shopper calls: failures the server wrote in
-- its log, requests that took too long, and what the server looks at by itself, such as its disk. The same problem
-- is one row however often it happens ("times"); "key" says which problems are the same. Nothing here is about a
-- person: numbers, addresses and what is in quotes are blanked out of every message before it is kept.
create table problem (
  id         bigint generated always as identity primary key,
  kind       text not null check (kind in ('failure', 'slow', 'check', 'test')),
  key        text not null unique,
  what       text not null,                      -- such as "IllegalStateException", or "Took more than 3 seconds"
  place      text not null,                      -- such as "POST /api/shop/orders"
  sample     text not null,                      -- the last time: its messages, and the lines of code it went through
  times      int  not null check (times > 0),
  first_at   timestamptz not null,
  last_at    timestamptz not null,
  told_at    timestamptz,                        -- when the owners were last emailed about it
  told_times int  not null default 0,            -- how many times it had happened by then
  done_at    timestamptz                         -- when an owner marked it dealt with; it opens again when it comes back
);
create index on problem (last_at);

-- An email may go to a person of the shop, such as an owner told about a problem: it is nobody's message of a phone.
alter table outbox_message
  alter column phone drop not null,
  add check (phone is not null or channel = 'email');
