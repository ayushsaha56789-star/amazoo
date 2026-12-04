-- While the shop is busy with codes, a sign-in code only goes to a number that has an account (see Codes). A no then
-- counts against the network that asked, as a code would, so that nobody can find out, number after number, which
-- numbers have an account. Like the asker of a code, each network is a hash made with a secret of the server; no phone
-- number is kept, and a no is forgotten after the hour.
create table code_refusal (
  asker text        not null,
  wide  text        not null,
  at    timestamptz not null default now()
);

create index on code_refusal (at);
