-- A 3D model of a product, which a shopper can turn and look at from every side, and on a phone stand in their own
-- room. A model is one glTF binary file (.glb), kept like the photos and videos: checked when it is uploaded, stored
-- under its own address and never changed there. It has no width or height, but its size in bytes (the shop says how
-- large it is before a phone fetches it) and the names of the colours it can be shown in (glTF material variants,
-- named as the product's colours are).
alter table media
  drop constraint media_kind_check,
  add constraint media_kind_check check (kind in ('photo', 'video', 'model')),
  alter column width drop not null,
  alter column height drop not null,
  add constraint media_size_check check (kind = 'model' or (width is not null and height is not null)),
  add column bytes bigint check (bytes > 0),
  add constraint media_model_bytes_check check (kind <> 'model' or bytes is not null),
  add column variants text[] not null default '{}';

-- At most one model a product. Removing it, or the product, leaves the stored file, as with photos.
create table product_model (
  product_id bigint primary key references product on delete cascade,
  media_id   uuid not null references media,
  alt        text not null check (alt <> '')
);
