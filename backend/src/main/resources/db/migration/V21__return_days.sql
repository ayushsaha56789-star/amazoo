-- Each thing of an order keeps the days it may be sent back after delivery, as the page of its product said when it
-- was bought: the product's days may change later, and the shopper keeps the days they were shown. 0 days: it can only
-- come back when it arrived damaged, wrong, or different from its photos, which everything can within 7 days.

alter table order_item add column return_days int not null default 7 check (return_days between 0 and 60);

-- the orders before this were shown the days of their products too
update order_item i
set return_days = p.return_days
from product_variant v
join product p on p.id = v.product_id
where v.id = i.variant_id;

-- from now on each order says it
alter table order_item alter column return_days drop default;
