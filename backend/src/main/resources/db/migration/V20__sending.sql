-- Texts and emails really leave (phase 5). A message waits in the outbox until a service took it, and is tried again
-- when the service is down: "tries" counts the tries, "tried_at" is the last one, "next_try" is when the next one may
-- be, and "trouble" says what went wrong the last time, in words for the owner. A message that will not be sent any
-- more has "failed_at".

alter table outbox_message
  add column text_key  text,                         -- an SMS: which text of the list it is, such as 'ORDER_PLACED'
  add column variables text,                         -- an SMS: what changes in its words, one line each, as it was sent
  add column tries     int not null default 0,
  add column tried_at  timestamptz,
  add column next_try  timestamptz not null default now(),
  add column failed_at timestamptz,
  add column trouble   text;

-- what was put here before only ever showed in the test inbox, and is not sent now
update outbox_message
set failed_at = created_at, trouble = 'Only shown in the test inbox.'
where sent_at is null;

create index outbox_message_waiting on outbox_message (next_try) where sent_at is null and failed_at is null;

-- Each text is registered word for word on the DLT platform before it may be sent, and gets a template ID there. The
-- owner writes the IDs in the admin; "words" are the words as they were when the ID was written, so that a text whose
-- words changed since, such as with a new name of the shop, waits until it is registered again.
create table sms_template (
  text_key    text primary key,
  template_id text not null check (template_id ~ '^[0-9]{12,25}$'),
  words       text not null,                         -- with {#var#} where the words change
  changed_at  timestamptz not null default now()
);

insert into shop_setting (key, value) values
  ('sms.header', ''),                                -- the sender ID of the texts, such as AMAZOO
  ('sms.entity', '');                                -- the ID of the business on the DLT platform (principal entity)
