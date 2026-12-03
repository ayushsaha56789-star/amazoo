-- Invoices. An order gets its invoice when it is packed, because the paper goes in the box and GST asks for it before
-- the things leave. Its number is the next one of the financial year (April to March), with no gaps, at most 16
-- letters as rule 46 of the CGST rules asks: AZ/26-27/000001. An invoice keeps the seller as they were on its day, so
-- changing the details later changes no invoice made before. An order cancelled after packing keeps its invoice,
-- marked cancelled, and its number is never used again.

-- The seller on every invoice, as the owner and their accountant give it. Until then the invoice names the shop and
-- has no tax in it; with a GSTIN it is a tax invoice. The first two digits of a GSTIN say the seller's state.
insert into shop_setting (key, value) values
  ('seller.legal-name', ''),       -- the name the business is registered under; empty: the shop's name
  ('seller.address', ''),          -- the registered address, as it is written on letters
  ('seller.gstin', ''),            -- 15 letters and digits
  ('seller.return-address', ''),   -- where parcels that come back go; empty: the address above
  ('invoice.prefix', 'AZ');        -- the start of every invoice number

-- The tax of a product: its HSN code (4, 6 or 8 digits) and its GST rate in percent. Prices include the tax.
alter table product add column hsn text not null default '' check (hsn ~ '^([0-9]{4}|[0-9]{6}|[0-9]{8})?$');
alter table product add column gst_rate numeric(4, 2) check (gst_rate between 0 and 40);

-- The same, written onto the things of an order when its invoice is made: a later change of the product changes no
-- invoice.
alter table order_item add column hsn text not null default '';
alter table order_item add column gst_rate numeric(4, 2);

-- The last serial number of each financial year. Taken in the same transaction as the packing, so a packing that
-- fails takes no number, and two people packing at once never get the same one.
create table invoice_year (
  year text primary key check (year ~ '^[0-9]{2}-[0-9]{2}$'),    -- 26-27: from April 2026 to March 2027
  last int  not null check (last > 0)
);

-- Kept for as long as the law asks, so an order that has an invoice cannot be deleted.
create table invoice (
  order_id       bigint primary key references orders,
  number         text not null unique check (length(number) <= 16 and number ~ '^[A-Z0-9/-]+$'),
  year           text not null references invoice_year,
  serial         int  not null check (serial > 0),
  issued_at      timestamptz not null,
  seller_name    text not null check (seller_name <> ''),
  seller_address text not null default '',
  seller_gstin   text not null default '' check (seller_gstin ~ '^([0-9]{2}[0-9A-Z]{13})?$'),
  cancelled_at   timestamptz,
  unique (year, serial)
);
