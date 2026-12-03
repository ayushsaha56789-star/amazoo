-- What the shop sends to people's phones. Until texts are really sent (phase 5), a text stays here unsent, and the
-- test inbox of the laptop shows it. Kept for a week, long enough to answer "I never got it".

create table outbox_message (
  id         bigint generated always as identity primary key,
  channel    text not null check (channel in ('sms')),
  recipient  text not null,                               -- a phone number, as +91 and ten digits
  purpose    text not null,                               -- why it is sent, such as 'sign-in'
  body       text not null,
  created_at timestamptz not null default now(),
  sent_at    timestamptz                                  -- empty until it has really left
);

create index on outbox_message (recipient, created_at);
create index on outbox_message (created_at);
