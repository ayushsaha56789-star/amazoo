-- An email address a shopper may add to the account. It is confirmed with a code sent to it, and from then on what the
-- shop texts them goes there too: orders, returns, complaints, and the alerts they asked for. The codes that sign in
-- or confirm an order only ever go to the phone they prove.

alter table customer
  add column email    text check (email = lower(email) and length(email) <= 254 and email ~ '^[^@\s]+@[^@\s]+\.[^@\s]+$'),
  add column email_at timestamptz;                     -- when it was confirmed

-- the code that confirms an email goes to that email, and has its own waits, as the other codes do
alter table phone_code
  drop constraint phone_code_purpose_check,
  add constraint phone_code_purpose_check check (purpose in ('sign-in', 'order', 'email'));

-- An email waits in the outbox as a text does. "phone" is whose message it is, so that "I never got it" finds both.
alter table outbox_message
  drop constraint outbox_message_channel_check,
  add constraint outbox_message_channel_check check (channel in ('sms', 'email')),
  add column subject text,
  add column phone   text;

update outbox_message set phone = recipient;

alter table outbox_message
  alter column phone set not null,
  add check ((channel = 'email') = (subject is not null));

create index on outbox_message (phone, created_at);
