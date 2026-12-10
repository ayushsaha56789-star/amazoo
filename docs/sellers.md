# Sellers

Other businesses may sell on the shop. They apply on the shop's page **Sell on Amazoo** (`/sell`). The owner reads each
application on the admin website, on the page **Sellers**, and approves or refuses it. An approved seller then adds
their own products on the admin website, under **Your products**, sets their prices and stock, and sees the orders
that hold their things under **Your orders**.

## Who does what

- **A business** applies on `/sell`. It signs in on the shop with its mobile number first, as a shopper does, and needs
  a confirmed email address on its account page: the link to the seller account comes by email.
- **The owner** reads the applications, and approves, refuses or stops. Only owners see the Sellers page. The other
  staff do not.
- **An approved seller** signs in on the admin website, with a password and the phone app for codes, as the staff do.
  They see only **Your seller account**, **Your products**, **Stock and prices**, **Your orders** and their account
  page, nothing of the shop's work.
- Every step goes into the log, with who did it.

## The form

| Box | What the shop checks, on the page and again on the server |
| --- | --- |
| Name shoppers see | Up to 60 letters. No web or email addresses and no phone numbers, as shoppers see it |
| Name of the business | Up to 100 letters, as the GST certificate has it |
| Name of who we talk to | Up to 80 letters |
| PAN of the business | 5 letters, 4 digits and a letter. The 4th letter is one of A, B, C, F, G, H, J, L, P and T |
| GSTIN | 15 characters. The last one is a check character, which catches a typing mistake. Characters 3 to 12 are the PAN above. The first 2 digits are the state of the pickup address |
| Pickup address, town, state and PIN code | The address up to 200 letters, a state of India, a PIN code of 6 digits |
| Name on the bank account | Up to 100 letters |
| Account number, typed twice | 9 to 18 digits, both the same |
| IFSC | 4 letters, a 0, and 6 letters or digits, such as SBIN0001234 |

The mobile number and the email address are those of the shop account: both were confirmed with a code.

The shop checks how these numbers are written. It does not ask the government or the bank whether they are real. **The
owner checks that**, before approving: look the GSTIN up on the GST portal ("Search Taxpayer"), and check that the name
of the business and the state are the same.

## Limits

- A mobile number, a PAN and a GSTIN have **one application at a time** that is waiting or approved.
- A mobile number applies **at most 3 times in 30 days**, so that nobody floods the owner.
- One internet connection sends at most 20 applications an hour, its neighbourhood 60, and everybody together 600.

## What happens next

- After sending, the page says **Application received**. It promises no time: the owner answers when they can.
- **Approve**: the shop makes the seller's account on the admin website, with the work "Seller" only, and emails the
  seller a link to choose a password and set up the phone app. The Sellers page also shows the link once, to send it
  another way if the email does not arrive. It works once, for 3 days. **Make a new link** gives a new one, for example
  for a lost phone; the old one stops working.
- **Refuse**: needs a reason. The applicant reads it in an email and on `/sell`, and may apply again.
- **Stop**: needs a reason. The seller's account is switched off at once, and the seller reads the reason in an email.
  A stopped seller may apply again, as a new application.
- **The commission**: what the shop takes of what a seller sells. It is the setting `marketplace.commission`, with no number in
  the code, and it is not set at first. Approving does not wait for it, so applications can be answered, but **no
  seller sells before it is set**: the Sellers page then says "Not selling yet". The shop itself always sells.
- Seller accounts are not on the Staff page, and the Staff page cannot give anybody the work "Seller".

## A seller's products

- **Your products** is the same page the shop's staff use for products, with the same checks: the label the law asks
  for, the GST rate, the photos, the films, the sizes and colours, a price no higher than the MRP. A seller sees and
  changes **only their own products**. Another product's number gives "not found", so it tells nothing.
- **Stock and prices** is the shop's stock page, again with the seller's own products only.
- A seller picks a department of the shop and never adds one. What goes well with a product, the search words, coupons
  and the shop's settings stay the shop's work.
- A seller's product **is on sale only when all of these hold**: it is put on sale, the seller is not stopped, the
  owner has set the commission, and the seller has written how shoppers reach them (below). Until the commission is
  set, the product page tells the seller "Amazoo has not set its commission yet"; until the seller writes how shoppers
  reach them, it says shoppers cannot see yet how to reach its seller. Either way the product goes on sale by itself
  once that is done. The Sellers page says "Not selling yet" for both.
- **Stopping a seller** takes all their products off sale at once: shoppers no longer find them, their pages say "not
  found", and a cart that has one says it can no longer be bought, so nobody orders it.
- The owner and the staff see every product, with **Sold by** and the seller's name, and can show one seller's products
  only with the Seller box on the Products page. The shop's own products sell as before.
- Every change a seller makes goes into the log, under their name, as the staff's changes do.

## A seller's orders

- **Your orders** lists the orders that hold the seller's things, newest first, 50 to a page. An order shows up once
  it is confirmed: one still waiting for its code, or one that lapsed, does not.
- Each order shows its number, how far it is (To pack, Packed, With the courier, and so on), when it was confirmed, the
  day the shopper was promised, and **only the seller's own things** in it: name, colour, size, SKU, how many, the
  price each and what they come to. Things of the shop or of other sellers in the same order stay hidden.
- It shows **nothing of who placed the order**: no name, phone number or address. The shop keeps those to itself.
- The page only shows. The shop packs and sends the parcels as before: one order is one parcel today, and a seller
  sending their own parcels waits for the courier company the owner picks later.

## How shoppers reach a seller

The e-commerce rules ask the shop to show, next to everything another seller sells, who the seller is and how to reach
them. So a seller writes, on their own page of the admin website, under **How shoppers reach you**:

- a **customer care phone** and **email**, a **website** if they have one (it must start with https) and their
  **Udyam number** if they have one, such as UDYAM-MH-01-0001234;
- their **grievance officer**, who answers complaints: a name, what they are in the business (such as Owner), and a
  phone, an email address or both.

The page checks each of them, and the server checks them again. The log says which of them changed, never what they say.
Until they are written, nothing of the seller's is on sale.

What shoppers see:

- On every product page, **Sold by** with the seller's name and town. It links to the seller's page, `/seller/` and the
  seller's number. A cart line of another seller says "Sold by" and the name too.
- The **seller's page** shows the name shoppers see, since when they sell here, the business with its address and
  GSTIN, the Udyam number, the customer care phone, email and website, and the grievance officer. It also says the
  shopper may complain to the shop itself, which answers within 48 hours, with a link to the complaints page.
- It never shows the seller's PAN, bank account, mobile number, sign-in email or who the shop talks to, and nothing
  about the seller's shoppers.
- A stopped seller's page still shows, with "This seller does not sell here any more", so a shopper with an order from
  them can still reach them. A number that is not a seller, or the shop's own row, says "This seller is not here".
- The shop's own products say "Sold by Amazoo" and link to the help page, where the admin settings give the shop's own
  details.

## How buyers rate a seller

The e-commerce rules ask the shop to show any rating of a seller before a shopper buys. So buyers rate the other
sellers, with stars only:

- A shopper who is signed in rates a seller once something they ordered from that seller was **delivered** to them:
  1 to 5 stars, one rating for each seller. They do it on **Your reviews** (/reviews), under **Rate the sellers**, and
  may change it or take it back at any time.
- Shoppers see how many buyers rated a seller and the average, to one decimal, on the seller's page and next to "Sold
  by" on the product page. Never who rated, and never one rating on its own.
- There are no words to read, so nothing waits for a person of the shop, as reviews of products do.
- The shop's own row is not rated: its products have their reviews.
- The seller sees their rating at the top of their own page on the admin website.

## How a seller is paid

The shop takes the money from the shopper (cash on delivery, or online) and pays each seller what is theirs, on the
admin website page **Payouts to sellers**, which only those who look after the money open:

- A thing is the seller's once its order was **delivered**, its days to send it back are over (as the returns count
  them), and no return of that order is under way. A thing that came back and was refunded is not paid; a thing
  bought twice and sent back once is paid once.
- **Due today** lists, seller by seller, what is theirs and not paid yet. **Make the payouts** makes one payout for
  each of them, with a number of its own (the prefix of the shop's invoices, then `C/`, the financial year and a
  serial number), and writes the rates of that day into it. Each thing of an order is paid once.
- A payout shows what shoppers paid for the seller's things (coupon taken off), the same without GST, and what the
  shop keeps:
  - **the commission**: the department's own, or else the one of the Shop details page;
  - **GST on the commission**, once the shop has a GSTIN;
  - **TCS**, the tax a marketplace collects under section 52 of the CGST Act, on the value without GST;
  - **TDS**, the tax a marketplace deducts on sellers' sales (section 194-O of the old Income-tax Act), on the value
    without GST.
  The rest goes into the seller's bank account.
- **No rate is in the code**. The TCS and TDS rates, the GST on the commission and a department's own commission are
  settings that only owners write, on the same page, **as the accountant confirms them**. Until the TCS and TDS rates
  are written, no payout is made.
- To pay, somebody who looks after the money opens the payout, asks for **the whole account number** (which goes into
  the log), pays from the shop's bank (NEFT, IMPS or UPI, nothing paid to another company), and writes the bank's
  number for the payment (UTR). The payout is then **paid**, and the whole number is not shown any more.
- The payout's **statement** is also the shop's invoice for its commission: the shop and its GSTIN, the seller's
  business, GSTIN and address, the bank account by its last 4 digits, each thing with its order number, and the sums.
  The Print button prints it.
- The seller finds **Your payouts** in their menu and on their own page, each with its statement. A seller never sees
  another seller's payouts, and nothing of who bought.
- A stopped seller is still paid what is theirs.

## In the database

- `seller_rating` keeps the stars, one row for each buyer and seller, with when they were given and last changed. It
  goes with the buyer's account.
- `seller_contact` keeps how shoppers reach a seller, one row a seller, written by the seller. The shop's own row has
  none.
- `payout` keeps each payout, with the rates of its day, the shop as its invoice names it, and who made and paid it,
  with the UTR; `payout_line` keeps its things, each thing of an order once; `payout_year` counts the numbers of
  each financial year; `department_commission` keeps the commission of a department that has its own.
- `seller_application` keeps every application, with how it stands: waiting, approved, refused or stopped.
- `seller` is the table the products belong to (`product.seller_id`). Its first row is the shop itself, Amazoo, which
  sells its own products: it stays as it is. Approving an application adds a row to `seller`, under the name shoppers
  see, and the application keeps which row it made (`seller_application.seller_id`). Stopping the seller fills in
  `seller.stopped_at`; while it is empty, the seller sells.
- The seller's account on the admin website is a row of `staff`, and the application keeps which one
  (`seller_application.account_id`).

## What is kept, and for how long

See [personal-data.md](personal-data.md), under "Sellers". The bank account number is locked with a key made from
`SHOP_STAFF_KEY`: a stolen copy of the database does not show it, and the pages show only its last 4 digits. When the
key changes, the locked numbers can no longer be read.

## Open questions

- **For the lawyer**: the seller agreement. What sellers agree to before they sell (who answers to the shopper for a
  product, returns, the shop's commission, stopping a seller), and where they agree to it. Until it is written, the
  owner leaves the commission unset: approved sellers may get their products ready, but nothing of theirs is on sale.
- **For the lawyer**: how long to keep an application that was approved or stopped, once the seller deletes their shop
  account. Today it stays.
- **For the accountant**: GST and TCS. A marketplace collects TCS on what sellers sell through it and files GSTR-8 every
  month; it may also need to deduct TDS under section 194-O. Which applies to the shop, from when, the rates to write
  on **Payouts to sellers**, and what the payout statement must say to be the shop's invoice for its commission. See
  the questions in [marketplace.md](marketplace.md).
- **For the owner and the seller**: a refund after a payout (for example after a complaint, once the days to send a
  thing back are over) does not come off a later payout by itself: they settle it between them.
