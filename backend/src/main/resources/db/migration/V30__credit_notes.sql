-- Credit notes. When the money of a return is sent, the return gets a credit note in the same transaction: the paper
-- that lowers its order's invoice by what came back, as section 34 of the CGST Act and its rule 53 ask. It keeps the
-- seller as they were on its day, as an invoice does. Its number is the next one of the financial year in a series of
-- its own, with no gaps and at most 16 letters: CN/26-27/000001. What it lists, the things that came back and the
-- delivery charge when it was given back too, is kept already with the return, and the tax of each with the order.

-- The last serial number of each financial year, taken in the same transaction as the refund.
create table credit_note_year (
  year text primary key check (year ~ '^[0-9]{2}-[0-9]{2}$'),    -- 26-27: from April 2026 to March 2027
  last int  not null check (last > 0)
);

-- Kept for as long as the law asks, as the invoice it lowers is.
create table credit_note (
  return_id      bigint primary key references return_request,
  order_id       bigint not null references invoice,             -- the invoice it lowers
  number         text not null unique check (length(number) <= 16 and number ~ '^[A-Z0-9/-]+$'),
  year           text not null references credit_note_year,
  serial         int  not null check (serial > 0),
  issued_at      timestamptz not null,
  seller_name    text not null check (seller_name <> ''),
  seller_address text not null default '',
  seller_gstin   text not null default '' check (seller_gstin ~ '^([0-9]{2}[0-9A-Z]{13})?$'),
  unique (year, serial)
);

create index on credit_note (order_id);
