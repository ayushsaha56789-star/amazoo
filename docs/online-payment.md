# Paying online

How shoppers pay online, what happens to their money, what the shop keeps, and what is set up once before paying
online is turned on. For the owners, and for whoever looks after the server.

## In short

- **Shoppers pay on the payment company's own page**, Razorpay's: with UPI, a card, net banking or a wallet. The
  shop never sees a card number, a UPI id or a bank account. Cash on delivery stays as it is.
- **The money confirms the order.** An order that waits for its payment is confirmed the moment Razorpay has the
  money for it, of its whole amount.
- **Money that should not have come goes back by itself**, to the same card, UPI or bank account: money for an order
  whose time ran out, money that came a second time, and money of another amount. Nobody has to do anything.
- **So does the money of things sent back**, once they are back with the shop and checked: the return form asks for
  no UPI id or bank account.
- **Nothing is lost.** The shop asks Razorpay about every payment that is not settled yet, every minute. So an order
  or its money is never lost, not even when a phone dies in the middle of paying, or the shopper closes the page.
- **It is off until Razorpay's keys are set.** Without them shoppers pay in cash at the door, as before.

## How a shopper pays

1. At the checkout the shopper chooses **Pay online now** or **Cash on delivery**. Cash on delivery goes up to the
   shop's cash limit (₹5,000): an order over it is paid online. The cart says so too.
2. A shopper who is not signed in types the code that the shop texts to their number, as for cash. Then the shop makes
   a link at Razorpay for the order's total, and takes the shopper to Razorpay's page. The link works for 20 minutes,
   and the shop keeps the order's things for the shopper 5 minutes longer.
3. The shopper pays there, and Razorpay sends them back to the order's own page in the shop. That page asks how the
   payment went, and shows the order as placed and paid as soon as Razorpay has the money. The order's text says that
   there is nothing to pay at the door, the invoice says "Online payment", and the parcel's label says "PREPAID"
   with no cash to collect.
4. A shopper who comes back without paying, with the browser's Back button or after the bank said no, sees on the
   order's page that it is not paid yet, with the button **Go on paying**. The order is never placed twice.
5. A shopper who taps "Pay" again gets the same link while it has more than 2 minutes left. Otherwise the shop
   cancels the old link at Razorpay first, and makes a new one. So an order can be paid on one link only.
6. An order can be tried 50 times at most. After that the shopper places it again. An order that is not paid in time
   is not placed, and its things go back on the shelf.

A payment that fails, such as when the bank says no, moves no money: the shopper can try again on the same link.

An order paid online can be cancelled while it is still in the shop, like any other: its money goes back by itself,
and so does the money of a parcel that could not be delivered. A shopper whose parcels were refused at the door twice
is called before packing, but not for an order that is paid online.

## Things sent back from an order paid online

Their money goes back by itself, to how the order was paid, so the return form asks for no UPI id or bank account.
Only the account of the order sends its things back: a guest signs in with the number of the order first.

1. The shopper asks for the return on the order's page, and gets a text that says how much goes back, and that it
   goes back to how they paid.
2. Who packs books the pickup and checks the things when they are back, as for an order paid in cash. **Back and
   fine** puts them on the shelf again, and within a minute the shop asks Razorpay to send their money back, with
   the delivery charge too when that was ticked. Nobody of the staff sends it by hand, and nobody sees where it goes.
3. Once Razorpay says it went, the return is refunded: it gets its credit note, and the shopper a text. The bank
   takes 5 to 7 working days to show it.

When Razorpay says no for now, the shop tries again every hour for 3 days. When it says no for good, the refund is
marked **failed** with its reason, and the page **Online payments** shows it, to send again with one press. The
return stays "To refund" until the money went.

The three texts of such a return are in the admin's **Texts and emails** with all the others, to register on the
DLT platform before the shop opens.

## Money that goes back by itself

| What happened | What the shop does |
| --- | --- |
| The money came after the order's time ran out | All of it goes back. The order stays ended, and its things can be bought again. |
| The money came a second time, such as on an old link that was cancelled while the shopper was still paying on it | The second payment goes back, all of it. The order is paid once. |
| The money is of another amount than the order | All of it goes back. |

The shop sends a refund within a minute, and then asks once an hour how it stands, until Razorpay says it went. The
bank takes some working days to show it to the shopper. When Razorpay says no for good, the refund is marked
**failed**, with Razorpay's reason, and a person looks into it.

Money can also be sent back on purpose, such as for things sent back: at most what was paid and not sent back yet.
The shop counts what went back of every payment, so two refunds at the same moment cannot send back more than came.

## What the shop keeps, and what it never keeps

Kept, for every payment and refund: Razorpay's numbers of the link, the payment and the refund, the amount, the time,
how it stands, and one word for how it was paid (upi, card, netbanking, wallet, emi). That is enough to match every
rupee with Razorpay, and to answer a shopper who asks.

Never kept: card numbers, UPI ids, bank account numbers, names on cards, or anything else the shopper typed on
Razorpay's page. Those stay at Razorpay. The shop's logs name the order number only.

Razorpay's own messages are kept by their number for 30 days, so that a message that comes twice is acted on once.

## What the owners do once, before paying online is turned on

1. **Sign up at [Razorpay](https://razorpay.com) as a business.** Razorpay asks for the business's PAN, a bank account
   in its name, its address, and the shop's website, and it checks that the website shows its prices and its pages on
   returns, privacy, terms and contact. Its own sign-up page says what it asks today.
2. **Make the test keys.** In Razorpay's dashboard, in Test Mode, find **API Keys** in the account's settings and make
   a key. Its id starts with `rzp_test_`. The secret is shown only once: keep it in the password manager, never in an
   email or a chat, and give both to whoever looks after the server, in person or through the password manager.
3. **Make the webhook**, so that Razorpay tells the shop at once when something happens. Also in the account's
   settings, under **Webhooks**, add one with:
   - the address `https://` + the shop's address + `/api/shop/payments/razorpay`;
   - a secret of its own: a long random text from the password manager, not the key's secret;
   - these events: `payment_link.paid`, `payment_link.expired`, `payment_link.cancelled`, `refund.processed` and
     `refund.failed`.

   Test Mode and Live Mode have webhooks of their own: make it in both.
4. **Try it on the test website**, with the test keys and Razorpay's test cards and UPI ids. No money moves in Test
   Mode.
5. **Then the live keys.** Once Razorpay has checked the business, make keys in Live Mode (their id starts with
   `rzp_live_`) and the webhook in Live Mode, and give them to whoever looks after the server for the live shop.

## What whoever looks after the server sets

In the file `.env` next to `compose.yaml`:

```
SHOP_RAZORPAY_KEY_ID=rzp_test_...
SHOP_RAZORPAY_KEY_SECRET=...
SHOP_RAZORPAY_WEBHOOK_SECRET=...
SHOP_PRETEND_PAYMENTS=false
```

Then start the shop again with `docker compose up -d`. When it starts, its log says whether it pays with Razorpay in
test mode or in live mode. Without the webhook's secret it warns, and still works: it then only learns of a payment
by asking, within a minute.

- The key's id and secret go together: the shop does not start with one of them only.
- On the test website, which has a password, the server lets Razorpay's messages through to that one address without
  the password. Every message must carry Razorpay's signature, made with the webhook's secret; the shop turns away
  every other one, and believes no message by itself: a message only makes the shop ask Razorpay at once.
- To turn paying online off, take the three lines out and start the shop again. Payments that were on their way are
  still asked about, and money still goes back, once the keys are back.

## The pretend gateway: on a laptop and the test website

With `SHOP_PRETEND_PAYMENTS=true` the shop pays with a pretend gateway instead of Razorpay: its page is on the shop's
own server, and has two buttons, "Pay" and "The bank says no". **No money moves.** It forgets everything when the
server stops. On a laptop it is on by itself; on the test website it is on only when set.

The shop does not start with it while Razorpay's keys are set, nor anywhere but on a laptop or the test website (the
profiles `local` and `samples`; the live shop runs without a profile). So a live shop can never take an order as
paid without money.

## How the shop keeps up

- **Every minute** it asks Razorpay about the links that are due, and sends or asks about the refunds that are due,
  for at most 20 seconds at a time; what is left waits for the next minute.
- **A link is asked about** every minute while it is open; once more 5 minutes after it would have ended, for a
  payment that was on its way at that moment; never again once it is paid; and not at all after a week.
- **The shopper's page** asks too while it waits, at most once every few seconds.
- **When Razorpay cannot be reached**, nothing is lost: the shop asks again a minute later, and a shopper who taps
  "Pay" is told that paying online does not work just now, and can try again or pay in cash.
- Each link and each refund is taken up by one at a time, also when the shop runs on several servers, so that
  nothing is sent twice.

## The daily match

- **Every morning at 6:30** (Indian time) the shop matches the day before with Razorpay: every payment Razorpay took,
  every refund it gave back, and what it paid into the bank that day, less its fees, next to what the shop has. A day
  of the week before that was not matched, such as when the server was off, is matched with it.
- **What differs** waits for a person: a payment or refund that only Razorpay has, one that only the shop has, or one
  of another amount. Matched again, a difference that is gone closes by itself; one that a person closed stays closed.
- **A refund Razorpay says no to** waits, and is tried again every hour with the same number, so that it never goes
  twice. Once it is 3 days old it has failed, and a person can send it again, as a new refund in its place.

### The page "Online payments" on the admin website

For who looks after the money, and the owners. It shows:

- whether paying online is on, and through which gateway;
- the differences to look into, the oldest first. Each is closed with the reason, which is kept with it and written in
  the log of its order, for the accountant;
- the refunds that need a person: one that failed, with the button "Send again", and one that waits while Razorpay
  says no, with Razorpay's reason;
- the days of the last 30 that were matched: payments, refunds, what came into the bank, fees and the differences
  open. A day of the last year can be matched again with the button "Match this day", such as after a late refund.

With the pretend gateway nothing is matched by itself, since it forgets everything when the server stops: there the
button matches a day.

## What comes next

- Razorpay's live keys, once the owners have signed up and Razorpay has checked the shop (see above).
