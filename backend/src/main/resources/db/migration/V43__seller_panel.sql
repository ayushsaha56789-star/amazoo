-- The seller panel: other sellers look after their own products, prices and stock.
--
-- What Amazoo keeps of the price of a thing another seller sells, in percent. Empty until the owner sets it on the
-- admin website (Shop details): until then nothing of another seller is on sale. The repository holds no figure.
insert into shop_setting (key, value) values ('marketplace.commission', '');

-- A seller's own products, found at once
create index product_seller on product (seller_id, state);
