-- How buyers rate another seller, as the e-commerce rules ask the shop to show any rating of a seller next to what
-- they sell. Only an account with a delivered order of something the seller sells rates them: 1 to 5 stars, one rating
-- for each seller, which it may change or take back at any time. Shoppers see only how many rated a seller and the
-- average, never who rated. Deleting the account deletes its ratings. The shop's own row is not rated here: its
-- products have their reviews.
create table seller_rating (
  seller_id   bigint not null references seller (id),
  customer_id bigint not null references customer (id) on delete cascade,
  stars       int    not null check (stars between 1 and 5),
  rated_at    timestamptz not null,
  changed_at  timestamptz not null,
  primary key (seller_id, customer_id)
);

create index on seller_rating (customer_id);
