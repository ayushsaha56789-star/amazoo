-- What a product is, what it costs, how many are left and when it arrives.

create table shop_setting (
  key        text primary key,
  value      text not null,
  changed_at timestamptz not null default now()
);

insert into shop_setting (key, value) values
  ('shop.name', 'yourshop'),            -- the final name waits for the trademark check
  ('delivery.charge', '49'),            -- sample, to be decided by the owner
  ('delivery.free-from', '499'),        -- sample, to be decided by the owner
  ('delivery.home-pin', '560001'),      -- the area shown before a shopper types a PIN code
  ('order.most-of-one', '9'),           -- sample, to be decided by the owner
  ('order.cash-limit', '5000');         -- sample, to be decided by the owner

-- One row (the owner of the shop) until phase 9. The link exists now, so other sellers need no rebuild later.
create table seller (
  id         bigint generated always as identity primary key,
  name       text not null check (name <> ''),
  created_at timestamptz not null default now()
);

insert into seller (name) values ('yourshop');

create table category (
  id       bigint generated always as identity primary key,
  slug     text not null unique check (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
  name     text not null unique check (name <> ''),
  position int  not null default 0
);

-- Photos and videos. The files sit in a folder (later in the object storage), only their description is here.
create table media (
  id         uuid primary key,
  kind       text not null check (kind in ('photo', 'video')),
  width      int  not null check (width > 0),
  height     int  not null check (height > 0),
  seconds    numeric(5, 1) check (seconds > 0),
  tone       text not null default '#e5e5e5' check (tone ~ '^#[0-9a-f]{6}$'),
  widths     int[] not null default '{}',
  created_at timestamptz not null default now()
);

create table product (
  id                bigint generated always as identity primary key,
  slug              text not null unique check (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
  seller_id         bigint not null references seller,
  category_id       bigint not null references category,
  name              text not null check (name <> ''),
  summary           text not null default '',
  facts             text[] not null default '{}',
  dispatch_days     int  not null default 2 check (dispatch_days between 1 and 30),
  return_days       int  not null default 7 check (return_days between 0 and 60),
  state             text not null default 'draft' check (state in ('draft', 'live', 'stopped')),
  position          int  not null default 0,
  -- label details an Indian online shop must show (Packaged Commodities Rules 2011, rule 6)
  country_of_origin text not null default '',
  common_name       text not null default '',
  net_quantity      text not null default '',
  maker_role        text not null default 'maker' check (maker_role in ('maker', 'packer', 'importer')),
  maker_name        text not null default '',
  maker_address     text not null default '',
  unit_amount       numeric(12, 3) check (unit_amount > 0),
  unit_name         text not null default '',
  care_name         text not null default '',
  care_address      text not null default '',
  care_phone        text not null default '',
  care_email        text not null default '',
  version           int  not null default 0,
  created_at        timestamptz not null default now(),
  changed_at        timestamptz not null default now()
);
create index product_by_category on product (category_id, position, id) where state = 'live';

-- A shirt is one product; each colour and size is a variant with its own price and stock.
create table product_variant (
  id         bigint generated always as identity primary key,
  product_id bigint not null references product on delete cascade,
  sku        text not null unique check (sku <> ''),
  colour     text not null default '',
  colour_hex text not null default '' check (colour_hex ~ '^(#[0-9a-f]{6})?$'),
  size       text not null default '',
  position   int  not null default 0,
  active     boolean not null default true,
  mrp        numeric(12, 2) check (mrp > 0),
  unique (product_id, colour, size)
);

create table product_photo (
  id         bigint generated always as identity primary key,
  product_id bigint not null references product on delete cascade,
  media_id   uuid   not null references media,
  colour     text   not null default '',
  alt        text   not null check (alt <> ''),
  position   int    not null default 0
);
create index product_photo_of on product_photo (product_id, position, id);

create table product_video (
  id         bigint generated always as identity primary key,
  product_id bigint not null references product on delete cascade,
  media_id   uuid   not null references media,
  poster_id  uuid   not null references media,
  caption    text   not null check (caption <> ''),
  position   int    not null default 0
);
create index product_video_of on product_video (product_id, position, id);

-- Every product is tagged once; the search word list does the rest.
create table product_tag (
  product_id bigint not null references product on delete cascade,
  kind       text   not null check (kind in ('use', 'person', 'material', 'occasion', 'word')),
  value      text   not null check (value <> ''),
  primary key (product_id, kind, value)
);

create table price (
  variant_id bigint primary key references product_variant on delete cascade,
  amount     numeric(12, 2) not null check (amount > 0),
  currency   char(3) not null default 'INR',
  changed_at timestamptz not null default now()
);

-- Every change of a price. "Lowest in 30 days" is a question to this table and never typed by hand.
create table price_history (
  id         bigint generated always as identity primary key,
  variant_id bigint not null references product_variant on delete cascade,
  amount     numeric(12, 2) not null check (amount > 0),
  currency   char(3) not null default 'INR',
  valid_from timestamptz not null,
  valid_to   timestamptz check (valid_to >= valid_from)
);
create unique index price_history_open on price_history (variant_id) where valid_to is null;
create index price_history_of on price_history (variant_id, valid_from);

create table stock (
  variant_id bigint primary key references product_variant on delete cascade,
  quantity   int not null default 0 check (quantity >= 0),
  changed_at timestamptz not null default now()
);

-- The areas we deliver to, by the first digits of the PIN code. The longest match wins.
create table pin_area (
  prefix     text primary key check (prefix ~ '^[1-9][0-9]{1,5}$'),
  place      text not null check (place <> ''),
  extra_days int  not null default 0 check (extra_days between 0 and 30)
);
