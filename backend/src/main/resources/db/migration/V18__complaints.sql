-- Complaints. A signed-in shopper writes what went wrong, about one of their orders or not, and gets a text at once
-- with the number of the complaint: that confirms it. As the e-commerce rules ask, a person of the shop answers within
-- 48 hours, and the complaint is resolved within one month; the admin shows the nearest deadline first, and says which
-- are late. Shopper and shop write to each other until the shop closes it, saying what was done.

create table complaint (
  id          bigint generated always as identity primary key,
  number      int    not null unique check (number between 100000 and 999999),  -- shown as C-123456
  customer_id bigint not null references customer on delete cascade,
  order_id    bigint references orders,
  about       text   not null check (about in ('delivery', 'product', 'return', 'money', 'other')),
  made_at     timestamptz not null default now(),
  answer_by   timestamptz not null,                     -- 48 hours after it was made: a person answers by then
  resolve_by  timestamptz not null,                     -- a month after it was made: resolved by then
  answered_at timestamptz,                              -- the first answer of a person
  closed_at   timestamptz,
  closed_by   bigint references staff,
  check (answer_by > made_at and resolve_by > answer_by),
  check ((closed_at is null) = (closed_by is null)),
  check (closed_at is null or answered_at is not null)  -- closing it answers it too
);

create index on complaint (customer_id, made_at);
create index on complaint (closed_at, answer_by);

-- What the shopper and the shop wrote, in order. The last words of the shop, when it closed the complaint, say what
-- was done.
create table complaint_message (
  id           bigint generated always as identity primary key,
  complaint_id bigint not null references complaint on delete cascade,
  staff_id     bigint references staff,                 -- who of the shop wrote it; empty when the shopper did
  body         text   not null check (body <> '' and length(body) <= 2000),
  written_at   timestamptz not null default now()
);

create index on complaint_message (complaint_id, id);

-- Who answers shoppers. They read complaints, with the phone number and the order of who made them, and the texts the
-- shop sent to a phone in the last week, without the codes in them.
insert into role (code, name, about, position) values
  ('answers', 'Answering shoppers', 'Complaints, answered within their deadlines, and the texts sent to a phone.', 6);
