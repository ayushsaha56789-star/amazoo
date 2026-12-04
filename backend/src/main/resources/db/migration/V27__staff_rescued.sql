-- SHOP_STAFF_RESCUE makes a link for an owner once. A setting that nobody took away again would otherwise write a new
-- link into the log of the server at every start. A start without the setting forgets this, for the next time.
alter table staff add column rescued_at timestamptz; -- when SHOP_STAFF_RESCUE made a link for this owner
