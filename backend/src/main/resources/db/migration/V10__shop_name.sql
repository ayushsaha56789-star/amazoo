-- The owner chose the shop's name on 2026-12-03 (the trademark search is still to do). It is at the top of every page,
-- in the texts the shop sends, and in the admin's authenticator. Only the placeholder is replaced: a name the owner
-- has set in the admin stays.

update shop_setting set value = 'Amazoo', changed_at = now() where key = 'shop.name' and value = 'yourshop';

update seller set name = 'Amazoo' where name = 'yourshop';
