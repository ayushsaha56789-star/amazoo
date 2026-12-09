-- How shoppers reach another seller, as the e-commerce rules ask the shop to show next to everything that seller sells:
-- their customer care phone and email, their website and Udyam number if they have them, and the grievance officer
-- who answers complaints, with what they are in the business and a phone, an email address or both. The seller writes
-- them on their own page of the admin website. A seller without a row here sells nothing (Catalogue.SELLS). The shop's
-- own row never has one: the shop's own details are the admin settings that the help page shows.
create table seller_contact (
  seller_id bigint primary key references seller (id),
  care_phone text not null check (care_phone <> '' and length(care_phone) <= 30),
  care_email text not null check (care_email <> '' and length(care_email) <= 120),
  website text not null default '' check (length(website) <= 200),
  udyam text not null default '' check (udyam = '' or udyam ~ '^UDYAM-[A-Z]{2}-[0-9]{2}-[0-9]{7}$'),
  officer_name text not null check (officer_name <> '' and length(officer_name) <= 80),
  officer_designation text not null check (officer_designation <> '' and length(officer_designation) <= 80),
  officer_phone text not null default '' check (length(officer_phone) <= 30),
  officer_email text not null default '' check (length(officer_email) <= 120),
  changed_at timestamptz not null,
  check (officer_phone <> '' or officer_email <> '')
);
