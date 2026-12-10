# What the shop keeps about people

Where every piece of personal data of the shop lives, why, how long it stays, and what happens to it when a shopper
downloads a copy or deletes their account. For the owner, and for whoever looks after the server. The privacy page of the
shop (/privacy) says the same to shoppers in their words: when one of the two changes, change the other too.

The law that asks for all this is the Digital Personal Data Protection Act 2023 with its Rules of 2025 (the DPDP law).
Points marked **to check with the lawyer** are the shop's best reading of it, not yet a lawyer's.

## Shoppers

| What | Where in the database | Why | How long |
| --- | --- | --- | --- |
| Mobile number | `customer.phone` | Signing in with a code, texts about orders, the courier's call | Until the account is deleted |
| Email address, if they add one | `customer.email` | A copy of every text, the full copy of a complaint | Until they remove it, or delete the account |
| What they agreed to, word for word, and the day | `consent` | To show that they said yes | While the account lives |
| The browsers signed in | `customer_session`: only a hash of the cookie | Staying signed in | 90 days after the last visit, or until they sign out |
| Name, address and number of each order | `orders`, with `order_item`, `shipment`, `payment`, `cash_collection`, `invoice`, `credit_note`, `parcel_back`, `order_call` | Delivering (with the call before packing, once parcels to the number were refused at the door), the invoice and the credit note of a return, the tax law | About 8 years: 6 years after the yearly tax return of its year is due. An order never confirmed with its code: 30 days |
| UPI ID or bank account, for a return | `return_request.upi`, `account`, `ifsc`, `holder` | Sending the money back | Until the return is closed. Then only a hidden form stays, such as "bank account ending 1234", in `return_request.sent_to` and `refund.sent_to` |
| Complaints and their messages | `complaint`, `complaint_message` | Putting things right | While the account lives |
| Reviews, if they write one | `review`, `review_photo`: the name they chose, the stars, the words and the photos, without what the camera wrote into a photo | Showing them to everybody, once a person of the shop let them show | Until they delete it, or the account |
| Stars for another seller, if they give some | `seller_rating`: the seller, the stars, when given and last changed | Showing how many buyers rated a seller and the average, never who | Until they take them back, or delete the account |
| "Tell me when it is back" | `alert_request`, with the number | The text when it is back | While the account lives |
| "Tell me when the price comes down" | `price_alert`, with the number, the price asked for and the price then | The text when the price comes down | While the account lives |
| Cart and wishlist | `cart`, `cart_line`, `wishlist`, `wish`: under the random number of the browser, not the person | Keeping them | Of a guest: 30 days after the last change. Of an account: while it lives |
| A wishlist they share, if they do | `wishlist_share`: the random token of the link, and the name they gave the list. The link shows the things on the list and their prices to whoever has it, never who made it | Showing the list to the people they send the link to | Until they stop sharing it, or delete the account |
| The texts and emails sent | `outbox_message`: number or address, and the words | Sending them, and showing staff that they went | 7 days |
| The codes texted | `phone_code`: only a hash of the code | Signing in, adding an email address, deleting an account | 1 day |
| Where a code or an order was asked from | `phone_code.asker` and `wide`, `orders.asker` and `wide`, `code_refusal`: hashes made with a secret of the server, which cannot be turned back into an internet address | Stopping anyone who asks again and again | Codes: 1 day. Refused codes: 1 hour. Orders: while they wait for their code |
| Networks that start carts, search for missing things, or tell of a failure in a page | Only in the memory of the server, as the same hashes | The same | 1 hour; failures in pages 1 day |
| Accounts deleted | `erased_account`: the old number of the account and the time, nothing else | Deleting them again after the shop is brought back from an older backup | For good: it names nobody, only a number that belongs to no account any more |

Nothing else: no age, no gender, no internet addresses in logs, no adverts, no other company's trackers. The browser
keeps four small notes of its own, which the privacy page lists: signed in, the cart's random number, the PIN code, and
light or dark.

**Searches** (`search_log`) keep only the words that found nothing, with no person or browser attached: not personal
data.

**Often bought together**: next to a product and next to the cart, the shop shows what at least 3 different mobile
numbers bought in one order with it, counted from the orders of the last year that went ahead (not those waiting for
their code, cancelled, or come back to the shop). The orders of a deleted account do not count (`orders.hidden_at`).
Only the count is used: no number is shown, nothing new is kept, and what a person looks at is not followed. **To check
with the lawyer**: that counting the orders this way needs no consent of its own, beyond the line on the privacy page.
"Goes well with this" (`goes_with`) comes before it: the other products the team chose for each product, in the admin
website. It uses nothing of shoppers: not personal data.

## Staff

| What | Where | How long |
| --- | --- | --- |
| Name, email address, password (only a hash), the secret of the phone app (locked with `SHOP_STAFF_KEY`) | `staff` | While they work here; "Switch off" on the Staff page ends their access at once |
| What each person did, such as packing an order or answering a complaint | `audit_log`: it can only grow, nobody can change a line | 1 year, then it goes by itself |
| Wrong sign-ins | `staff_try` | 1 day, or 7 days after a wait |

## Sellers

Businesses that apply on the shop's page "Sell on Amazoo": see [sellers.md](sellers.md).

An approved seller sees the orders that hold their things, with only those things, and nothing of the shopper who
placed them: no name, phone number or address.

Those who look after the shop's money see a seller's payouts, with the business, its GSTIN and address from the
application. To pay a payout that is due, they may ask for the whole bank account number, which goes into the log;
once the payout is paid, it is not shown any more. A seller sees only their own payouts.

| What | Where | Why | How long |
| --- | --- | --- | --- |
| The application: the name shoppers see, the business, who we talk to, the mobile number and email address of the shop account, PAN, GSTIN, the pickup address, the name on the bank account, IFSC | `seller_application` | Deciding, picking up the parcels, paying the seller | Waiting or refused: until the shop account is deleted. Approved or stopped: while the shop works with the seller, and after it for what the law asks (**to check with the lawyer**) |
| The bank account number | `seller_application.bank_account`, locked with a key made from `SHOP_STAFF_KEY`; `seller_application.bank_last4` for the pages | Paying the seller | The same |
| Why it was refused or stopped | `seller_application.reason` | Telling the applicant | The same |
| The seller's account on the admin website | `staff`, as for the staff, with the work "Seller" | Signing in to their own page | Until it is stopped, which switches it off |
| The name shoppers see, once approved, and when the seller was stopped | `seller`, the row its products belong to | Knowing whose products they are | As long as products or orders of the seller are kept |
| How shoppers reach the seller: the customer care phone and email, the website, the Udyam number, the grievance officer's name, what they are in the business, their phone and email | `seller_contact`, written by the seller | Showing them on the seller's page and next to their products, as the e-commerce rules ask | The same, and the seller changes them whenever they like |
| The payouts: what the seller sold and was paid, the commission and the taxes, the shop as its invoice named it that day, who made and paid each payout, the bank's number for the payment (UTR) | `payout`, `payout_line` | Paying the seller, the shop's invoice for its commission, and the tax returns | As long as the tax laws ask (**to check with the accountant**), also after the seller stops |

## Who else sees it

- The courier: name, address and number of an order.
- The company that sends the texts, and the one that sends the emails: the number or address, and the words.
- The company whose computers run the shop and keep the backups: the backups are locked with a key only the shop has.
- The police, a court or another authority, only when the law requires it.

## The backups

A backup is a copy of the whole database, locked, kept for **up to 13 months**: see [backups.md](backups.md). A backup is
never used to bring one account back. When the whole shop is brought back from an older backup, the accounts deleted
since then come back too, for a moment: the server deletes them again within the hour, using `erased_account`.

## A copy for the shopper

On their account page, under "What we keep about you", a shopper downloads a file such as
`amazoo-your-data-2026-12-05.json`. It holds what the shop shows them: their account and what they agreed to, the
browsers signed in, their orders, their complaints with the answers, their reviews, their stars for sellers, their alerts (when a thing is back
and when its price comes down), wishlist with its link when it is shared, cart, their applications to sell on the shop
(without the whole bank account number), and the texts and emails of the last 7 days (with the codes in them hidden). Its "alsoKept" lines say what else the shop keeps, which is not in the
file: the activity log, the codes for a day, and the backups. Hashes and the browser's random number are never in it.

## Deleting an account

A shopper deletes their account themselves, on the page "Delete your account" (/account/delete), reached from their
account page and the privacy page. Staff cannot do it for them: if somebody asks by complaint, point them to that page.

1. Not yet while an order is on its way, a return is not over, or a complaint is open. The page says which, and the
   account can be deleted once it is over.
2. A code is texted to the number, the same as for signing in, and with the same limits. Only the person with the phone
   can delete the account, not somebody who only has a browser that is signed in.
3. When the code is right, at once:
   - **Goes**: the account with the number and the email address, what they agreed to, every browser signed in (they
     are all signed out), complaints, reviews, stars for sellers, alerts, price alerts, cart, wishlist with the link that shares it, and
     the texts and emails to the number, and
     their applications to sell on the shop that wait or were refused.
   - **Stays, for the law only**: the orders, with their invoices, returns, refunds, credit notes and cash. They are set apart: no
     longer tied to the account or to any browser, and the shop shows them to nobody any more, not even to somebody who
     gets the same number later. Staff can still look them up, for the law. The words the shopper wrote in a return go.
     Each order gets a line in its log: "Its shopper deleted their account: the order is kept for the law only".
   - **Stays, while the shop works with the seller**: an application that was approved or stopped, as the shop may owe
     the seller money or need to answer for what they sold. **To check with the lawyer**.
   - **Stays its time**: the codes (1 day, so that deleting cannot undo the limits on them), the activity log (1 year)
     and the backups (up to 13 months).
4. The same number can make a new account at any time. It starts empty.

**To check with the lawyer**: that keeping the orders of a deleted account set apart for about 8 years is what the tax
law asks and the DPDP law allows; and the words of the privacy page.

## Other requests

Shoppers may also ask to have what is kept put right or filled in, name a person who may use their rights for them, or
complain. They write from their account ("Write to us"): a person answers within 48 hours, and it is done within one
month. The grievance officer, named on the Help page, sees to every such complaint.

If personal data is ever seen by somebody who should not see it, follow [if-data-leaks.md](if-data-leaks.md).
