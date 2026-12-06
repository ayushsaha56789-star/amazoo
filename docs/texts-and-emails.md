# Texts and emails

How the shop's texts (SMS) and emails reach shoppers, and how to connect the shop to the services that send them. For
the owner, and for whoever sets up the live server.

## What the shop sends

- **Texts** go to a shopper's mobile number: the sign-in code, the code to confirm an order, each step of an order, a
  return, a refund and a complaint, and the one message a shopper asks for when something is back in stock, or when
  its price comes down to what they said.
- **Emails** go to shoppers who added an email address to their account and confirmed it with a code. They get the same
  news as their texts, and the full words of their complaints.

Every message first goes into the shop's outbox. The server then hands it to an SMS service or an email service. If a
service does not take a message, the server tries again after half a minute, 2 minutes, 10 minutes, an hour and
3 hours. A code is tried sooner (after 15 seconds, 30 seconds, then 1, 2 and 4 minutes), because it only works for
10 minutes. After six tries, or when trying again cannot help, the message is given up.

Where to see how it goes, in the admin website:

- **Texts and emails** (owners only): whether texts and emails leave, how many wait, how many were sent or given up in
  the last 24 hours, and the last troubles with their reasons.
- **Complaints → Texts and emails to a mobile number**: what one number was sent in the last week. Each message says
  "Sent", "Waiting to be sent", or "Not sent" and why. Codes stay hidden.

## Three ways a server can be set up

| Server | What happens | How |
| --- | --- | --- |
| The laptop, and the private test website | Nothing leaves. Each text and email only shows in a test inbox on the sign-in page. | The laptop: already set (the profile `local`). The test website, behind its password: `SHOP_TEST_INBOX=true`. |
| The live server before the shop opens | Real texts and emails, but only to the phone numbers on a short list. | `SHOP_TEXTS_ONLY_TO`, see below. |
| The open shop | Everything leaves. | The live server without `SHOP_TEXTS_ONLY_TO`. |

The test inbox must never be on in the live shop: anyone could read the sign-in codes there. So it is a setting of its
own, off unless it is set, and the server does not start with it on while `SHOP_SMS_URL` or `SHOP_MAIL_HOST` is set.
Its mailbox never shows emails to the people of the shop, such as those about problems on the server.

## The settings on the server

The keys and passwords of the services are **only** set on the server, as environment variables of the server program:
in the file `.env` next to `infra/server/compose.yaml` (see `.env.example` there), which only the server can read. A
value with a `$` or a `#` in it goes between single quotes. They are never written in the admin website, never in the
database, and never in GitHub. After changing them, restart the server. The admin page **Texts and emails** then says
whether they are right, without ever showing them.

| Setting | What it is |
| --- | --- |
| `SHOP_TEST_INBOX` | `true` only on the laptop and the private test website: nothing is sent, and the sign-in page shows every text and email instead. Empty on the live server. |
| `SHOP_TEXTS_ONLY_TO` | Before the shop opens: the only phone numbers that get messages, with commas between them, such as `+91 98000 00001, 9800000002`. Messages to other numbers are not sent. Remove it on the day the shop opens. |
| `SHOP_SMS_URL` | The web address the SMS service gives for sending a text, with places such as `{to}` and `{text}` (see below). It starts with `https://`, so that nobody on the way can read the key and the codes. |
| `SHOP_SMS_BODY` | Only if the service wants what is sent in a body (POST): the body, with the same places. A body that starts with `{` is sent as JSON; any other as a form. Without it, the server only opens the web address (GET). |
| `SHOP_SMS_TYPE` | Only if the service wants another kind of body than JSON or a form, such as `text/plain`. |
| `SHOP_SMS_AUTH` | Only if the service wants its key in a header: the header, such as `authorization: Bearer THE-KEY`. |
| `SHOP_SMS_OK` | Only if the service answers "yes" even when it did not take the text: a regular expression for the words it answers when it did, such as `"status"\s*:\s*"success"`. |
| `SHOP_MAIL_HOST` | The SMTP server of the email service, such as `smtp.example.com`. |
| `SHOP_MAIL_PORT` | Its port: `587` (the usual one) or `465`. |
| `SHOP_MAIL_USER`, `SHOP_MAIL_PASSWORD` | The user name and password (or key) the email service gives for SMTP. |
| `SHOP_MAIL_FROM` | The address the emails come from, of the shop's own domain, such as `orders@amazoo.example`. Shoppers see it with the name of the shop. |
| `SHOP_MAIL_SECURITY` | `starttls` for port 587 (the usual), `ssl` for port 465. |

## Texts (SMS)

In India a business may only send texts it registered first, word for word, on a DLT platform (the one of Jio, Airtel,
Vi or BSNL). Any other text is stopped on its way. So there are two steps: register, then connect.

### 1. Register on a DLT platform (the owner)

The SMS service you sign up with shows you the way to its DLT platform. There:

1. **Register the shop as a business**, a "principal entity", with the papers the platform asks for, such as the
   business's PAN. The platform gives it an ID, most often of 19 digits.
2. **Register a sender ID**, a "header", such as `AMAZOO`: phones show it as who the text is from. It has 3 to 11
   capital letters or digits; most often it is 6 letters.
3. **Register each text as a content template.** In the admin, open **Texts and emails**: each text is listed with its
   words, ready to copy with the button "Copy the words", and the kind of template it needs:
   - **Service Implicit** for the texts about a shopper's own sign-in, orders, returns and complaints.
   - **Service Explicit** for "Back in stock" and "Price came down": messages the shopper asked for. For each request
     the shop keeps when the shopper asked and the words they agreed to, as the platform may ask to see that agreement.

   Copy the words exactly, `{#var#}` and all: `{#var#}` marks what changes from one text to the next, such as a code or
   an order number. Each template gets a template ID.
4. **Write the IDs in the admin**, on the same page: the sender ID, the ID of the business, and the template ID of each
   text. Then press "Save the IDs". Every change is written in the log.

A text without its template ID is not sent: it is held for a few hours, and goes out at its next try if its ID is
there by then. When the name of the shop changes, the words of every text change with it: the page then says "Its words
changed: please register it again". Register those texts again and write their new IDs.

### 2. Connect the SMS service (whoever sets up the server)

Each Indian SMS service has its own way to be asked, which its guide for developers shows: a web address, and the
names of what it wants. Write that address in `SHOP_SMS_URL` (and the body in `SHOP_SMS_BODY`, if it wants one), with
these places where the service wants each thing. The server fills them in for each text: in a web address or a form
written the way web addresses need, and in JSON inside its quotes.

| Place | What the server writes there |
| --- | --- |
| `{to}` | The mobile number as 91 and ten digits: `919800000001` |
| `{plus}` | The same with a plus: `+919800000001` |
| `{ten}` | Only the ten digits: `9800000001` |
| `{text}` | The words of the text, as the shopper reads them |
| `{template}` | The template ID of this text |
| `{sender}` | The sender ID (header), such as `AMAZOO` |
| `{entity}` | The ID of the business on the DLT platform |
| `{values}` | Only what changes in the text, in the order of its `{#var#}`, with `\|` between them, for services that fill in the registered template themselves |
| `{v1}` … `{v9}` | Each of those alone: the first, the second, … |
| `{id}` | A number of this text, such as `176485123442`: the same each time the server tries it again, and another for every other text. Many services take such a number (as a "reference" or "client ID") and leave out a text they already took with it, so that a text tried again is not paid for twice. Use it where the service has a place for it. |

Two made-up examples. Your service's own names go where these say `key`, `to`, `message` and so on.

A service that is asked with its key in the web address:

```
SHOP_SMS_URL=https://sms.example.com/api/send?key=THE-KEY&sender={sender}&to={to}&message={text}&template_id={template}&entity_id={entity}
```

A service that wants JSON, with its key in a header, and answers `"status": "success"` when it took the text:

```
SHOP_SMS_URL=https://api.sms.example.com/v1/messages
SHOP_SMS_BODY={"sender": "{sender}", "to": "{plus}", "message": "{text}", "template_id": "{template}", "entity_id": "{entity}"}
SHOP_SMS_AUTH=authorization: Bearer THE-KEY
SHOP_SMS_OK="status"\s*:\s*"success"
```

The server never keeps the answer of the service, nor writes the web address or the text in its log: they may hold a
key or a code.

## Emails

1. **Sign up with an email-sending service** that offers SMTP, and add the shop's domain to it.
2. **Add the records it gives you** to the domain (where the domain was bought). Without them most emails land in spam:
   - **SPF**: a TXT record that says which services may send emails for the domain, such as
     `v=spf1 include:<what the service says> ~all`. A domain has only one SPF record: if there is one already, add the
     service to it.
   - **DKIM**: a key (TXT or CNAME records) with which the receiving side checks that the email really comes from the
     domain and was not changed on the way.
   - **DMARC**: a TXT record at `_dmarc.<the domain>` that says what to do with emails that fail those checks. Start
     with `v=DMARC1; p=none; rua=mailto:<an address that reads the reports>`, and once the reports show that only the
     shop's own emails use the domain, change `p=none` to `p=quarantine`.
3. **Set the `SHOP_MAIL_…` settings** on the server, and restart it.

Each email comes from the name of the shop and `SHOP_MAIL_FROM`. Answers go to the email address of customer care that
the owner wrote in **Shop details**; without one, answers go to `SHOP_MAIL_FROM`. Each email is marked as sent by a
machine, so that "away" answers do not come back to it.

Some companies that rent servers block the ports of email until asked. If the admin says "The email service could not
be reached", ask them to open port 587 (or 465).

## Before the shop opens

1. Set the services up as above, with `SHOP_TEXTS_ONLY_TO` holding a few phone numbers of the shop's own people.
2. Sign in on the shop with each of those numbers, place an order, and write a complaint. Check that the texts arrive,
   and the emails too, for an account with a confirmed email address. Messages to other numbers say "This server only
   sends to the phone numbers on its list for now".
3. On the day the shop opens, remove `SHOP_TEXTS_ONLY_TO`, check that `SHOP_PROFILES` and `SHOP_TEST_INBOX` are empty
   (no sample products, no test inbox), and restart the server.

## How many codes, and how many orders wait

Each code costs money, and codes could be used to annoy people, so the server limits who gets how many:

- **One phone number**: a new code after 30 seconds, then after longer waits; at most 8 codes of a kind a day, used or
  not. A sign-in code, a code for an order and a code for an email address are three kinds.
- **One mailbox**: 3 codes a day, whichever accounts asked for them, and however its address is written: a `+word`
  before the `@` and the dots of a Gmail address make no difference, so `a.sha+shop@gmail.com` counts as
  `asha@gmail.com`.
- **One network**, such as a home or an office: 50 codes an hour. **The networks next to it**, as an internet company
  hands them out: 150 an hour together.
- **The whole shop**: from 400 codes in an hour, a code only goes to a network that asked for none in that hour, and a
  sign-in code only to a number that already has an account. Saying no to a number without an account then counts
  against its network as a code would, so that nobody can find out, number after number, which numbers have an
  account. At 500, none go until the hour is over. From 400, the owners get an email about it (see
  [when-something-breaks.md](when-something-breaks.md)).
- **Orders that wait for their code**: one for each phone number (a new one takes the place of the one before, which
  gives back what it held in the stock), 3 from one network, and 10 from the networks next to it. Confirming an order
  makes room for the next one; an order that is not confirmed lapses after 15 minutes.

Where a request came from is kept only as a scrambled code made with a secret of the server, never the address itself:
for a day with a code, for an hour with a no of a busy hour, and with an order only while it waits for its code. The
mailbox a code went to is kept the same way. The codes themselves are removed a day after they were sent: the server
tidies once an hour.

Good to know:

- Many phones of one mobile company can share one internet address; Jio, Airtel and Vi do this. If shoppers often see
  "Many codes were asked for from your network" or "Several orders from your network wait for their code", the limits
  may be too low: tell whoever looks after the server. They are `FROM_ONE_PLACE` and `FROM_AROUND` in
  `backend/src/main/java/app/shop/customer/Codes.java`, and `WAITING_FROM_ONE_PLACE` and `WAITING_FROM_AROUND` in
  `backend/src/main/java/app/shop/storefront/Checkout.java`.
- Someone who knows a shopper's number can place an order for it, and so take the place of an order of the shopper's
  that waits for its code. Nothing else happens: the shopper places their order again.
- The laptop that runs the shop for its tests asks from itself as often as it needs, and none of these limits counts
  it. A live server never does this: only the laptop sets `shop.laptop.unlimited`.

## When something is not sent

The admin page **Texts and emails** lists the last troubles. What each means:

| The admin says | What to do |
| --- | --- |
| No SMS service is set up on this server yet. / No email service is set up on this server yet. | Set the settings of that service on the server, and restart it. |
| SHOP_SMS_URL is not a web address … / SHOP_SMS_URL starts with http:// … / SHOP_SMS_AUTH is not a header like "authorization: the key". / SHOP_SMS_OK is not a regular expression. / SHOP_MAIL_FROM is empty … / SHOP_MAIL_FROM is not an email address. / SHOP_MAIL_SECURITY is not starttls, ssl or none. | That setting is written wrong: correct it, and restart the server. |
| The sender ID of the texts is not written yet … | Write it in **Texts and emails** in the admin. |
| This text is not registered yet … | Register it on the DLT platform, and write its template ID in the admin. |
| Its words are not those it was registered with … | The words changed, as after a new name of the shop: register the text again, and write its new template ID. |
| The SMS service said no (…) … | Check the key, and that the sender ID and the template IDs are the ones of the DLT platform. Check that the account of the SMS service has money left. |
| The SMS service answered, but not that it took the text (SHOP_SMS_OK) … | Check the account of the service and the template ID. If the service did send it, `SHOP_SMS_OK` does not match its answer: correct it. |
| The SMS service could not be reached. / The email service could not be reached. | Mostly a passing trouble: the message is tried again by itself. If it stays, check the web address or the host, the port and the security, and the status page of the service. |
| The SMS service did not answer in time. | The service may have sent the text all the same. A text with a code is not sent again, as each copy costs money: the shopper asks for a new code. Another text is tried again, with the same `{id}`. If it stays, check the status page of the service. |
| The email service did not take the user name and password of the server … | Check `SHOP_MAIL_USER` and `SHOP_MAIL_PASSWORD`. |
| The email service did not take the email. | Check the service's own page: the domain may not be confirmed yet, or a daily limit was reached. |
| The email service refused the address it was to go to. / The email address is not one an email can go to. | The shopper's address does not work. Nothing to do; the shopper still gets the text. |
| This server only sends to the phone numbers on its list for now (SHOP_TEXTS_ONLY_TO). | As it should be before the shop opens. Remove the setting on opening day. |
| The code stopped working before it could be sent. | A code is never sent late. The shopper asks for a new one. |
