-- Paying online, the part for who looks after the money (phase 7): the daily match with the gateway, its differences,
-- and the refunds that need a person. A refund that failed can be sent again: the new one is for the same return, and
-- counts in the failed one's place (refund.replaced_by). So a return has one refund that did not fail, at most.
alter table refund drop constraint refund_return_id_key;
create unique index refund_return on refund (return_id) where status <> 'failed';

update role
   set about = 'Refunds to shoppers, with their UPI IDs and bank accounts, the cash from the courier, and the money paid online.'
 where code = 'money';
