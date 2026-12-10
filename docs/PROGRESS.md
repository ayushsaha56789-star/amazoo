# How far the shop is

Double-click `progress.cmd` in the main folder, or read this page. A line is ticked only after it was checked in the
running shop or by a test. "Share" counts lines, not days of work. Lines marked **(you)** need the owner.

<!-- table:start -->
| Phase | What | Built | Share | Waits for you | State |
| --- | --- | --- | --- | --- | --- |
| 0 | Design and foundation | 13 of 14 | 92 % | 1 | in work |
| 1 | Browse and search | 17 of 17 | 100 % | 2 | built, waits for you |
| 2 | Cart, wishlist, account | 11 of 11 | 100 % | 1 | built, waits for you |
| 3 | Checkout with cash on delivery | 9 of 9 | 100 % | 0 | finished |
| 4 | After the order | 10 of 10 | 100 % | 1 | built, waits for you |
| 5 | Get ready | 6 of 9 | 66 % | 7 | in work |
| 6 | Launch small, cash on delivery only | 0 of 3 | 0 % | 2 | not started |
| 7 | Online payment | 4 of 4 | 100 % | 1 | built, waits for you |
| 8 | Grow | 8 of 8 | 100 % | 0 | finished |
| 9 | Other sellers | 5 of 5 | 100 % | 1 | built, waits for you |
|  | **Whole project** | 83 of 90 | **92 %** | 16 |  |
<!-- table:end -->

## Phase 0: Design and foundation

- [x] The whole plan as a PDF
- [x] Clickable design of all main pages
- [x] The owner's go-ahead to build (1 December 2026)
- [x] Shop website: home, departments, product page
- [x] Admin website starts and shows the state of the shop
- [x] Server and database, with sample products
- [x] Shared design, icons and animation rules for both websites
- [x] Everything starts with one double-click (`start.cmd`)
- [x] Tests of the server
- [x] Tests of the whole shop in a real browser
- [x] The code is on GitHub
- [x] GitHub runs all tests on every change
- [x] The Docker images build
- [ ] A change reaches the private test website by itself
- [x] **(you)** Let the GitHub login of this laptop write to the repository
- [ ] **(you)** A small server for the private test website
- [x] **(you)** Check whether the name may be used: no live trademark called Amazoo on the official search of India (9 December 2026)
- [x] **(you)** First list of products (9 December 2026)

## Phase 1: Browse and search

- [x] Home, departments and product pages
- [x] Photos in several sizes
- [x] Several photos per colour: swipe and small photos
- [x] The text of every page can be read before any script has loaded
- [x] Server: search in normal words, with spelling help
- [x] Shop: search page with chips that can be removed
- [x] Spoken search, where the browser can
- [x] Filters, with country of origin
- [x] Short product videos, muted, with captions
- [x] The photo grows into the product page
- [x] Label details on every product page
- [x] Admin: sign-in
- [x] Admin: products
- [x] Admin: prices and stock
- [x] Admin: photos and videos
- [x] Admin: search word list
- [x] All tests pass, and the phase is on GitHub
- [ ] **(you)** About 20 real products with photos, videos, prices and label details
- [ ] **(you)** A few people who have never seen the shop try the search

## Phase 2: Cart, wishlist, account

- [x] Add to cart from every card, the product page and the wishlist
- [x] The cart that slides over the page
- [x] Sizes and colours
- [x] The delivery meter
- [x] Wishlist with the heart that fills
- [x] Save for later
- [x] The row that turns into Undo
- [x] "Tell me when it is back"
- [x] Sign-in with a phone code (test inbox until phase 5)
- [x] A guest's cart and wishlist join the account
- [x] All tests pass, and the phase is on GitHub
- [x] **(you)** Delivery charge, and from which amount it is free: ₹49, free from ₹499
- [x] **(you)** The most of one thing a person may buy: 9
- [ ] **(you)** Try it on a desktop now, and on an Android phone and an iPhone later

## Phase 3: Checkout with cash on delivery

- [x] One checkout page: address, PIN code check, delivery day, one button
- [x] Order as a guest with a phone code
- [x] Cash on delivery, with the largest cash order enforced
- [x] Stock is held for 15 minutes while the code is typed
- [x] Tapping the button twice makes one order
- [x] Two people buying the last one: one gets it, the other is told at once
- [x] The same total in the cart, at checkout and on the invoice
- [x] The drawn tick when the order is placed
- [x] All tests pass, and the phase is on GitHub
- [x] **(you)** A courier with cash on delivery, and the PIN codes you serve
- [x] **(you)** The return policy and the largest cash order

## Phase 4: After the order

- [x] Order tracking
- [x] SMS and email messages (test inbox)
- [x] Invoices
- [x] Cancel
- [x] Return and refund
- [x] Help page
- [x] Admin: pack, label, hand over
- [x] Admin: record a return
- [x] Admin: match the cash against the courier's list
- [x] All tests pass, and the phase is on GitHub
- [x] **(you)** Who packs and where, the return address: you pack for now, a team later, in your own town, and returns come back to the same place; you type the full address in the admin settings (10 December 2026)
- [ ] **(you)** Invoice details, support phone and hours: hours chosen (Monday to Friday, 10:00 to 18:00), invoices in the name Amazoo; still to come: the support phone, and the GSTIN after the GST registration

## Phase 5: Get ready

- [ ] The live server, closed to the public
- [x] Backups, and one brought back to life
- [x] Error alerts
- [x] Security check
- [x] Load test
- [x] Check for people who use a keyboard or a screen reader
- [x] Legal pages
- [ ] Real SMS texts in place of the test inbox
- [ ] Real emails in place of the test mailbox
- [ ] **(you)** SMS registration finished, with the text for a data leak too (a sample is in docs/if-data-leaks.md)
- [ ] **(you)** Sign-up with an email-sending service
- [ ] **(you)** Courier contract signed
- [ ] **(you)** Answers of the accountant and the lawyer (the lawyer's questions are marked "To check with the lawyer" in docs/personal-data.md and docs/if-data-leaks.md)
- [ ] **(you)** A grievance officer (the person who answers complaints; the law asks for the name and contacts on the website): you, the founder, as "Founder & Grievance Officer"; your name and the support phone go into the admin settings when the support SIM exists
- [ ] **(you)** Domain name (the shop's web address; emails are sent from it): picked on 5 December 2026, still to buy, best soon
- [ ] **(you)** A Backblaze B2 account for the backups away from the server (your pick), and a backup key for each owner (see docs/backups.md)

## Phase 6: Launch small, cash on delivery only

- [ ] The shop is open in a few PIN codes
- [ ] What real shoppers run into is fixed
- [ ] The daily matching of orders, parcels and cash adds up
- [ ] **(you)** Stock and packing material
- [ ] **(you)** One person who answers shoppers every day

## Phase 7: Online payment

- [x] UPI and cards at checkout, next to cash on delivery
- [x] Refunds to the same source
- [x] Daily match between orders and the gateway's money
- [x] A phone that dies in the middle never loses an order or money
- [ ] **(you)** A Razorpay account (your pick) and the bank account it pays into

## Phase 8: Grow

- [x] Reviews from real buyers only
- [x] Coupons with clear rules
- [x] Price alerts
- [x] A wishlist that can be shared
- [x] Recommendations that say why
- [x] More languages, Hindi first
- [x] Meaning-based search
- [x] The installable app
- [x] **(you)** The order of these steps: you left it to Claude, so they are built from top to bottom (5 December 2026)

## Phase 9: Other sellers

- [x] Seller sign-up with checks
- [x] Seller panel for products, stock and orders
- [x] Commission and payouts
- [x] Ratings
- [x] The duties of a marketplace
- [ ] **(you)** Seller agreement, commission, the accountant's answer on tax
