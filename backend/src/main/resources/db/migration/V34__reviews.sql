-- Reviews from real buyers (phase 8). Only an account with a delivered order of a product writes about it: one
-- review for each product, with 1 to 5 stars, words if they like, and up to 4 photos. Every new or changed review
-- waits until a person of the shop looked at it; it is shown, or not shown for one of the reasons the shop publishes.
-- The shop never changes what a shopper wrote, and shows bad reviews as well as good ones. It may answer under a
-- review.

create table review (
  id          bigint generated always as identity primary key,
  product_id  bigint not null references product on delete cascade,
  customer_id bigint not null references customer on delete cascade,   -- deleting the account deletes its reviews
  variant_id  bigint references product_variant on delete set null,    -- what they bought: its colour and size
  stars       int    not null check (stars between 1 and 5),
  title       text   not null default '' check (length(title) <= 80),
  words       text   not null default '' check (length(words) <= 2000),
  shown_name  text   not null check (shown_name <> '' and length(shown_name) <= 40), -- the name shown above it
  written_at  timestamptz not null default now(),
  changed_at  timestamptz not null default now(),
  version     int    not null default 1,       -- one more with every change of the shopper: a check is of one version
  state       text   not null default 'waiting' check (state in ('waiting', 'shown', 'hidden')),
  reason      text   check (reason in ('off-topic', 'rude', 'personal', 'advert', 'not-own', 'unlawful')),
  checked_by  bigint references staff,
  checked_at  timestamptz,
  answer      text   not null default '' check (length(answer) <= 2000), -- the shop's answer, shown under it
  answered_by bigint references staff,
  answered_at timestamptz,
  unique (customer_id, product_id),
  check ((state = 'hidden') = (reason is not null)),
  check ((state = 'waiting') = (checked_at is null)),
  check ((answer = '') = (answered_at is null))
);

create index on review (product_id, changed_at desc) where state = 'shown';
create index on review (state, changed_at);

-- The photos of a review, in the order they were added. Each is a photo of the media module, made smaller and
-- without what the camera wrote into the file (where and when it was taken).
create table review_photo (
  id        bigint generated always as identity primary key,
  review_id bigint not null references review on delete cascade,
  media_id  uuid   not null unique references media
);

create index on review_photo (review_id, id);

-- Photos nobody uses any more: of a review that was deleted (also with its account or its product), or taken away by
-- its shopper. Every hour the shop deletes their files and their rows of media.
create table media_unused (
  media_id uuid primary key,
  since    timestamptz not null default now()
);

create function review_photo_gone() returns trigger language plpgsql as $$
begin
  insert into media_unused (media_id) values (old.media_id) on conflict do nothing;
  return old;
end $$;

create trigger review_photo_gone after delete on review_photo
  for each row execute function review_photo_gone();
