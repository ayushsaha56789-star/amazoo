-- How shoppers reach a person, as the help page and the foot of every page show it. The e-commerce rules ask a shop to
-- show its customer care and its grievance officer, with their phone numbers and email addresses, and the officer's
-- name and designation. The owner writes them in the admin; until then each is empty, and the help page leaves out what
-- is not given.
insert into shop_setting (key, value) values
  ('care.phone', ''),              -- customer care: a phone number of India, as the owner writes it
  ('care.email', ''),
  ('care.hours', ''),              -- such as: Monday to Saturday, 10 am to 6 pm
  ('grievance.name', ''),          -- the grievance officer, as the rules ask
  ('grievance.designation', ''),   -- such as: Customer care manager
  ('grievance.phone', ''),
  ('grievance.email', '');
