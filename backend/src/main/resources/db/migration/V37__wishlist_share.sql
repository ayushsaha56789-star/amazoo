-- A wishlist its owner shares: whoever has the link sees the things on it at today's prices, never who made it. Only
-- an account shares its list, and the token is long and random, so that nobody finds a list by trying. Stopping
-- deletes the row, and sharing again makes a new link; deleting the account deletes the wishlist, and its link with it.

create table wishlist_share (
  owner   uuid primary key references wishlist on delete cascade,
  token   text not null unique check (token ~ '^[A-Za-z0-9_-]{22}$'),   -- 16 random bytes, as the link has them
  title   text not null default '' check (char_length(title) <= 40),   -- the name the list shows, '' for none
  made_at timestamptz not null default now()
);
