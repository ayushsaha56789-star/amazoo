-- The people who work here, what each of them may do, and who changed what.

create table role (
  code     text primary key check (code ~ '^[a-z]+$'),
  name     text not null unique,
  about    text not null,
  position int  not null
);

-- Packing, answering shoppers and money come with the pages they need.
insert into role (code, name, about, position) values
  ('owner', 'Owner', 'Everything, also the staff accounts and the log.', 1),
  ('products', 'Products and stock', 'Products, sizes, photos, videos, labels, stock, departments and the search words.', 2),
  ('prices', 'Prices', 'Prices, and whether a product is on sale.', 3);

create table staff (
  id         bigint generated always as identity primary key,
  name       text    not null check (name <> ''),
  email      text    not null unique check (email = lower(email)),
  password   text,                                          -- only a hash; none before the invitation was opened
  secret     bytea,                                         -- what the authenticator app knows too, encrypted
  step       bigint  not null default 0,                    -- the last code that was used: no code works twice
  active     boolean not null default true,
  stamp      uuid    not null default gen_random_uuid(),    -- a new one ends every sign-in from before
  last_in    timestamptz,
  created_at timestamptz not null default now()
);

create table staff_role (
  staff_id bigint not null references staff,
  role     text   not null references role,
  primary key (staff_id, role)
);

-- Spare codes, for the day the phone is lost. Only their hashes; a used one is deleted.
create table staff_spare (
  staff_id bigint not null references staff,
  hash     text   not null,
  primary key (staff_id, hash)
);

-- The link a person gets to choose a password. Only its hash; a used one is deleted.
create table staff_link (
  hash      text primary key,
  staff_id  bigint  not null references staff,
  new_phone boolean not null,
  until     timestamptz not null
);

-- How often somebody has tried. The keys are hashes: no addresses are kept.
create table staff_try (
  key   text primary key,
  times int  not null,
  last  timestamptz not null
);

create table audit_log (
  id         bigint generated always as identity primary key,
  at         timestamptz not null default now(),
  staff_id   bigint references staff,
  staff_name text   not null,
  subject    text   not null,
  subject_id bigint not null,
  sentence   text   not null check (sentence <> ''),
  changes    jsonb  not null default '[]'
);

create index on audit_log (staff_id, id);
create index on audit_log (subject, subject_id, id);

create function audit_log_is_final() returns trigger language plpgsql as $$
begin
  raise exception 'The log can only grow';
end
$$;

create trigger only_grows before update or delete or truncate on audit_log
  for each statement execute function audit_log_is_final();
