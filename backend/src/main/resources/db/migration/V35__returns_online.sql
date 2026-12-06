-- Returns of orders paid online (phase 7): their money goes back by itself to how the order was paid, the same card,
-- UPI or bank account, through the gateway. So the shopper types no UPI ID or bank account, and the return keeps none:
-- "sent_to" says "how it was paid". The return counts as refunded once the gateway says the money went.
alter table return_request drop constraint return_request_refund_to_check;
alter table return_request add constraint return_request_refund_to_check
  check (refund_to in ('upi', 'bank', 'source'));

-- The check of what is kept of where the money goes gets a way for "source": nothing. It had no name of its own, so it
-- is found by what it says.
do $$
declare
  payee text;
begin
  select conname into strict payee
    from pg_constraint
   where conrelid = 'return_request'::regclass and contype = 'c'
     and pg_get_constraintdef(oid) like '%refund_to = ''upi''%';
  execute format('alter table return_request drop constraint %I', payee);
end $$;

alter table return_request add constraint return_request_payee_check check (case
  when status in ('refunded', 'refused', 'withdrawn')
    then upi is null and account is null and ifsc is null and holder is null and closed_at is not null
  when refund_to = 'source' then upi is null and account is null and ifsc is null and holder is null
  when refund_to = 'upi' then upi is not null and account is null and ifsc is null and holder is null
  else upi is null and account is not null and ifsc is not null and holder is not null end);
