-- A shopper may delete their account (phase 5B-2). What the law asks the shop to keep stays: the orders with their
-- invoices, returns, refunds and cash, for about 8 years. Such an order belongs to no account or cart any more, and is
-- never shown in the shop again, not even to somebody who gets the same mobile number later.
alter table orders add column hidden_at timestamptz; -- when its shopper deleted their account: kept for the law only

-- The accounts that were deleted, by their number in the database alone: nothing else of them. Should the shop ever be
-- brought back from an older backup, an account on the list is deleted again. One made after the deletion that got
-- the same number is not: it is younger than the deletion.
create table erased_account (
  customer_id bigint primary key,
  erased_at   timestamptz not null default now()
);

-- An order that was never confirmed goes after 30 days, as the privacy page says.
create index on orders (placed_at) where status = 'lapsed';

-- The record of what staff did is kept for a year, as the privacy page says, and then goes. Younger rows can still be
-- neither changed nor deleted, and the whole log is never emptied at once.
drop trigger only_grows on audit_log;

create trigger only_grows before update or truncate on audit_log
  for each statement execute function audit_log_is_final();

create function audit_log_keeps_a_year() returns trigger language plpgsql as $$
begin
  if old.at > now() - interval '1 year' then
    raise exception 'The log can only grow';
  end if;
  return old;
end
$$;

create trigger kept_a_year before delete on audit_log
  for each row execute function audit_log_keeps_a_year();

create index on audit_log (at);
