-- The codes from the app on a phone are 6 digits, so that a wait of 15 minutes after 5 wrong ones still let somebody
-- with the password guess on, slowly, for ever. Each wait now lasts longer than the one before (see Attempts). The
-- count of the waits ends with a right code, a new password or phone, or a week without a try.
alter table staff_try
  add column locks        int not null default 0, -- how many waits there were, one after the other
  add column locked_until timestamptz;            -- the end of the wait, kept until the next try after it
