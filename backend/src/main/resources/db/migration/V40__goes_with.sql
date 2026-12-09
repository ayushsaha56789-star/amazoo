-- Goes well with this: for each product, the other products the shop's team chose to show next to it, in their order.
-- At most 8 for one product, never the product itself, and each other product once. It is the team's choice alone:
-- nothing in it comes from shoppers. When a product goes, its choices go with it, and it leaves the lists of others.
create table goes_with (
  product_id  bigint   not null references product on delete cascade,
  other_id    bigint   not null references product on delete cascade,
  position    smallint not null check (position between 0 and 7),
  primary key (product_id, other_id),
  unique (product_id, position),
  check (other_id <> product_id)
);

create index goes_with_other on goes_with (other_id);
