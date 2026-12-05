# If personal data leaks

What to do when personal data of shoppers or staff may have been seen, changed or deleted by somebody who should not
have: a laptop or phone of the staff lost, a password or key that got out, a staff account used by somebody else, a
backup in the wrong hands, or a hole in the shop. For the owner, and for whoever looks after the server. Where each piece
of personal data lives is in [personal-data.md](personal-data.md).

Two clocks start the moment anybody here first notices it, even when it is not sure yet: **6 hours** to tell CERT-In,
and **72 hours** for the full report to the Data Protection Board. Do not wait to be sure before you start.

## At once, in this order

1. **Write down the time** you noticed, and how. Keep writing down what you find and what you do, with the time: the
   Board asks for it, and it is easy to forget later.
2. **Stop it going on.**
   - A staff account: press **Switch off** for the person on the Staff page of the admin. That ends their access at
     once.
   - A password or key that got out: change it in the `.env` file on the server and start the server again. The
     settings are explained in `.env.example`. `SHOP_STAFF_KEY` is special: after a new one, every member of the staff
     sets up the phone app again.
   - The cookies of shoppers, if they may have got out: sign every shopper out, in the database, with
     `delete from customer_session;`. They sign in again with a code.
   - A hole in the shop that is not closed yet: take the shop offline until it is closed.
3. **Keep what shows what happened.** Before you restart or change anything more, save the server's log
   (`docker compose logs backend > log-YYYY-MM-DD.txt`) somewhere safe, off the server: a restart can lose it. The
   activity log of the admin cannot be changed by anybody, and stays a year. Do not delete anything to tidy up.
4. **Find out what was seen**: which data, of whom, how many people, between when and when. personal-data.md says where
   each piece lives.

## Within 6 hours: CERT-In

Tell CERT-In, the government's computer emergency team, of the incident: by email to `incident@cert-in.org.in`, or as
its website (cert-in.org.in) says at the time. Say what happened, when it was noticed, what systems and data, and what
was done so far. What is not known yet can follow later.

**To check with the lawyer**: the CERT-In directions of April 2022 ask for this within 6 hours. They also ask to keep
the logs of the computers for 180 days, in India. The shop keeps no logs with internet addresses in them, on purpose:
ask whether that rule applies to this shop, and which logs it means.

## Without delay: the Data Protection Board, and each person affected

**The Board**, on its website: at once, a short description of what happened, how much, when, where, and what it may
mean. Then **within 72 hours** the full report: what happened and why, what was done and will be done about it, what is
known of who did it, what changes so that it does not happen again, and how the people affected were told. The Board can
give more time if asked for in writing.

**Each person affected**, in plain words, through their account (by text, and email where they gave one):

- what happened, how much of their data, and when;
- what it may mean for them;
- what the shop did and is doing about it;
- what they can do themselves (for example: be careful with calls or texts that ask for a code or money);
- whom to ask: the grievance officer, with a number or email address that answers.

For example:

> Something went wrong at Amazoo. On 3 March somebody who should not have saw the names, addresses and mobile numbers
> of some of our shoppers, yours too. No payment details were in it. We closed the hole the same day. Please be careful
> with calls or texts that ask for a code or money: we never ask for them. Questions? Write to grievance@… or call …

The shop sends only the texts it registered on the DLT platform, word for word (see
[texts-and-emails.md](texts-and-emails.md)), so register a text like this one together with the others before the shop
opens, to have it ready. The list of numbers and addresses to write to comes from the database: whoever looks after the
server makes it, from what step 4 found.

**To check with the lawyer**: the DPDP Rules 2025 (rule 7) ask for both. Most of the Rules, this one too, come into force
about 18 months after they came out in November 2025, so from about May 2027; the shop does it from the day it opens all
the same, since the privacy page promises it. Not telling can cost up to ₹200 crore under the Act.

## When data was changed or deleted

Bring the shop back from the last backup from before the incident: see [backups.md](backups.md). Accounts that were
deleted since that backup come back with it for a moment: the server deletes them again within the hour.

## Afterwards

- Write down the whole story: what happened, when it was noticed, who was told and when, and what changes. Keep it
  with the other records of the shop.
- Make the change that stops it happening again, and check that it works.
- If a staff member was involved, see that their access stays off until it is cleared up.
