-- Where we deliver: the owner says it on the admin website, and a whole region of India can be one area. The first
-- digit of a PIN code is its region, as India Post counts them (1 and 2 the north, 3 and 4 the west, 5 and 6 the south,
-- 7 and 8 the east), so an area may now start with 1 digit as well as 2 to 6. The longest start that fits a PIN code
-- still wins: with 5 for South India and 560 for Bengaluru, 560001 is Bengaluru.
alter table pin_area drop constraint pin_area_prefix_check;
alter table pin_area add constraint pin_area_prefix_check check (prefix ~ '^[1-9][0-9]{0,5}$');
