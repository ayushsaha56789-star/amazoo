# When something breaks

How the shop's server notices that something went wrong, how the owners hear of it, and what to do. For the owner, and
for whoever looks after the server. When data is lost, or the whole server: [backups.md](backups.md) says how the shop
is brought back.

## What the server watches

The server keeps watch over itself, and every 15 seconds it looks at what it noticed:

- **Failures**: anything the server writes in its log as an error, such as an order it could not save because the
  database was away for a moment.
- **Slow answers**: a page or a request that took more than 3 seconds. A shopper who waits that long often leaves. The
  clock starts once what the person sent has arrived, so a slow line does not count as a slow shop. Photos and films,
  the files and forms people send in (such as a film for a product) and the health check are not timed: they take as
  long as the person's line is slow.
- **Failures in pages**: something that went wrong in a page of the shop, in a shopper's browser or while the server
  made the page, such as a button that does nothing because the code of the page failed. The page tells the server of
  it. A lost connection, a newer version of the shop that came online, and the add-ons of a browser are not told of:
  they are nothing to fix. One network, such as a home or an office, is heard about a failure once a day, and about
  at most 3 failures a day, so that one person alone can neither make the owners hear of a failure nor fill the
  Problems page. The laptop that runs the shop is heard each time.
- **Its own checks**:
  - texts or emails that wait more than 10 minutes to be sent;
  - many codes asked for in an hour: 400 or more, when the shop starts to hold codes back (see "How many codes" in
    [texts-and-emails.md](texts-and-emails.md));
  - a disk that is almost full: less than 5 GB free, or less than a tenth of the disk. This is the disk that holds the
    photos and the films, looked at every 10 minutes;
  - more problems at once than the watch can keep: more than 500 in 15 seconds. The rest are only counted, and the
    server's own log has them all;
  - more new failures in pages than the watch keeps in a day: more than 20. Any browser can tell the shop of a failure,
    so the rest are only counted. Those it already keeps go on being counted.

The same problem is one line, however often it happens: it says how many times it happened, and when.

## Where the owners see them

- **Problems**, in the admin (owners only): every open problem, the newest first. Each says what happened, where, how
  often and when, and whether the owners were emailed about it. Under "Details for whoever looks after the server" is
  what the server knew of it, with the button "Copy the details". Below are the problems dealt with in the last 30 days,
  and who hears of problems.
- **Overview**, in the admin: owners see the tile "Open problems", with how many there are. The number stands out when
  there are any, and "See the problems" opens the Problems page.
- **An email** to every owner whose account is in use. Other staff do not get it, and do not see the Problems page.

When a problem is dealt with, an owner presses "Mark as dealt with". It moves to the list of problems dealt with.

## The emails

| When | What happens |
| --- | --- |
| Something new goes wrong | It goes in the next email. At most one email goes every 15 minutes, with all that is new since the last one. |
| An answer is slow | The owners hear of it once it happened 5 times: one slow moment is no problem. |
| A page fails | The owners hear of it once it happened 3 times, where each network counts once a day: one browser can be odd, such as a very old one. The email says which failure, which page, and where in the files of the shop. What the page said is only on the Problems page, because anyone can send it. |
| A problem goes on | The owners hear of it again 6 hours after the last email about it, at the soonest, if it still happens. This goes on until it is marked as dealt with. |
| A problem marked as dealt with happens again | It is open again, counted from 1, and the owners hear of it in the next email. |

The email is called "Amazoo: a problem on the server" (or "Amazoo: 3 problems on the server"), with the name of the shop
as it is in **Shop details**. It lists up to 10 problems; the others are on the Problems page. Below them are the
details for whoever looks after the server: forward the email to them.

**To see that the emails arrive**, press "Send a test email" on the Problems page. Every owner gets an email called
"Amazoo: a test of the emails about problems" at once. One test may be sent each minute. The test also shows on the
page, as an open problem of the kind "Test": mark it as dealt with.

On the laptop and on the private test website no email leaves. The emails about problems show in the "Test mailbox" at
the bottom of the Problems page instead.

## What is kept, and what never is

- **Nothing about a shopper.** Before a problem is kept, the server blanks out (with "…") numbers of 4 digits or more,
  email and web addresses, internet (IP) addresses, the long IDs of the server, anything in quotes, and what the
  database says of a row it refused. Where it happened is the kind of request, such as
  `POST /api/shop/orders/{number}/cancel`, never a real order number.
- The server's own log keeps the whole message, on the server only.
- **From a page**, the server takes only the name and words of the failure (at most 500 letters, blanked out like the
  rest), the kind of page, such as `/p/:slug` (never which product or which order), and up to 8 places in the files of
  the shop. A page tells of at most 5 failures each visit. The server takes at most 4 KB each time, 10 a minute from one
  network and 60 a minute in all. Of the networks it holds only scrambled codes, made with a secret of the server, in
  its memory: for the minute and for the day, to count them. It writes none down.
- A problem is removed 90 days after it last happened. The page shows up to 100 open problems, and up to 20 dealt with
  in the last 30 days.
- Each "Mark as dealt with" and each test email is written in the **Log** of the admin, with who did it.

## What to do

| The Problems page says | What to do |
| --- | --- |
| A failure, such as "IllegalStateException, because of SQLException" | Forward the email, or send what "Copy the details" copies, to whoever looks after the server. When they have fixed it, mark it as dealt with. |
| A failure in a page, such as "TypeError in a page", at "Page /p/:slug, in a shopper's browser" | Open that kind of page in the shop and try what a shopper would do there. Send what "Copy the details" copies to whoever looks after the server. When a version of the shop that fixes it is online, mark it as dealt with. |
| More new failures in pages than the watch keeps in a day | Most often a new version of the shop that went wrong: tell whoever looks after the server at once. They may put back the version before. It can also be someone who sends failures on purpose; the shop goes on working. |
| Took more than 3 seconds | Once now and then, such as on a busy sale day, is fine: mark it as dealt with. If it comes back often, tell whoever looks after the server: the server may need more memory, or the database a faster way to find things. |
| Texts wait more than 10 minutes to be sent / Emails wait more than 10 minutes to be sent | Open **Texts and emails** in the admin: it says why. The section "When something is not sent" of [texts-and-emails.md](texts-and-emails.md) says what to do. While no email can leave, the emails about problems cannot leave either, but the Problems page and the Overview still show them. |
| Many codes were asked for in the last hour | Many shoppers may have come at once, such as on a sale day. More likely someone asks for codes on purpose, which costs money: tell whoever looks after the server. Mark it as dealt with when the hour is quiet again. |
| The disk is almost full | Tell whoever looks after the server today. Without room no photo or film can be added, and a database on the same disk stops taking orders. They make room, or move the shop to a larger disk. |
| More problems at once than the watch could keep | Something fails again and again. Forward the email to whoever looks after the server at once. |
| A test of the emails about problems | Your own test. Mark it as dealt with. |
| No email service is set up on the server, so the emails about problems wait until one is. | Whoever looks after the server sets up the email service: see [texts-and-emails.md](texts-and-emails.md). |

## Limits against misuse

Anyone on the internet can send the shop's server anything, as often as they like. So the server takes only so much
from one network (such as a home, an office or a mobile company), from the networks around it, and from all together,
and says so in a sentence:

| A shopper may see | When |
| --- | --- |
| Many new carts were started from your network in the last hour. Please sign in first, or try again later. | More than 60 carts or wishlists of guests were started from one network in an hour, 300 from the networks around it, or 10,000 in all. |
| This is too large to send at once. | More was sent at once than a shopper ever needs: 64 KB (a long address is less than 1 KB). The staff may send 1 MB, and photos and films up to 120 MB each. |
| Please say how long this is first. | A form or a file that did not say its size first. Browsers always say it, so only requests that someone made up meet this. |
| Please leave out the unusual characters. | A text with characters nobody types, which the database cannot keep. The unseen control characters in what people type are simply left out; line breaks and tabs stay. |

The list "Searches that found nothing" in the admin takes 20 searches an hour from one network, 100 from the networks
around it and 3,000 from all; the rest are let go without a word. It keeps 5,000 searches: when it is full, a new one
takes the place of the oldest that came only once.

Many phones of one mobile company can share one internet address. If shoppers often see "Many new carts were started
from your network", the limits may be too low: tell whoever looks after the server. None of these is a problem of the
server, so none shows on the Problems page.

## Wrong codes at the admin sign-in

Signing in to the admin takes the password, and then a code from the app on the person's phone or a spare code. After 5
codes that are not right, the account waits before it takes codes again: 15 minutes the first time, then 1 hour,
4 hours, and a day each time from then on. The count starts again after a right code, a new password, switching the
account off and on, or a week without a try.

Whoever types codes knows the password. So when such a wait begins, the person and the owners get an email,
"5 wrong codes for the account of …":

- If it was the person, nothing needs doing.
- If it was not, somebody else knows the password. The person chooses a new one under **Your account**, while still
  signed in somewhere; or an owner makes a link for a new password on the **Staff** page (**New link**), or switches
  the account off there. A new password also ends the wait.

## For whoever looks after the server

- **The whole story is in the server's log.** The Problems page and the emails only keep a blanked-out part: the kind of
  failure, the request, and up to 8 lines of the shop's own code it went through. Look in the log at the time the email
  gives (Indian time). A failure in a page is the exception: the server does not write it in its log, so for one in a
  browser the Problems page has all there is. One while the server made the page is also in the output of the website,
  as Angular wrote it.
- **Places in the files of a page** look like `/main-QSB2SOWM.js:1:23456`: a file of the shop as it was built, a line
  and a column. Only the source maps of that very build turn them into lines of the source code, so they are kept with
  each release, off the public website; that comes with the live server. A new build gives its files new names, so the
  same failure after a new build is a new problem.
- **Pages tell the server** at `POST /api/shop/page-error`, which anyone may use without signing in. That is why it
  takes so little, and so few (see above). Only a request from inside the shop's own server may say that a failure
  happened while the server made the page.
- **Pages run only their own scripts.** The shop and the admin tell the browser what a page may load and run (the
  header `Content-Security-Policy`): only the shop's own files, and in the shop also the scripts that the build wrote
  into the page, which carry a new code (a nonce) with every answer. A script that somebody got into the words of a
  page, such as the name of a product or an address, therefore does not run. The rules are in
  `frontend/projects/shop/src/page-nonce.ts` for the shop, and in `infra/server/Caddyfile` and `infra/local/start.mjs`
  for the admin, which keeps no script inside its page at all. If a page stays empty or a button does nothing after a
  change, the browser's console (F12) says "Refused to …" and names the rule that stopped it; the browser tests fail
  the same way.
- **The limits against misuse** are in the code: `NEW_FROM_ONE_PLACE`, `NEW_FROM_AROUND` and `NEW_IN_ALL` in
  `backend/src/main/java/app/shop/storefront/Shoppers.java`; `MISSED_FROM_ONE_PLACE`, `MISSED_FROM_AROUND` and
  `MISSED_IN_ALL` in `StorefrontController.java` next to it; `FROM_SHOPPERS` and `FROM_STAFF` in
  `backend/src/main/java/app/shop/platform/BodyLimit.java`; photos and films under `spring.servlet.multipart` in
  `application.yaml`. Caddy refuses first, with `request_body` in `infra/server/Caddyfile` (64 KB on the shop's
  website, 121 MiB on the admin's): keep the two in step. On the shop's website Caddy also answers "not found" for the
  server's addresses of the staff, which are on the admin's website only.
- **A network** is one IPv4 address, or the first half of an IPv6 address (a `/64`, which a home or a phone gets
  whole). The networks around it are the `/24` of an IPv4 address and the `/48` of an IPv6 address. Only scrambled
  codes of them are kept, made with a secret of the server.
- **The server must see each shopper's own address**, as Caddy says it, for IPv6 too. If all shoppers seemed to come
  from one address, such as the one Docker uses when it passes IPv6 on to a container, the limits would hold up all
  shoppers at once, and that address would count as inside the server. That is why the shop's own network in
  `infra/server/compose.yaml` has IPv6 on (`enable_ipv6`), which needs Docker 27 or newer. How to check it on the live
  server: "IPv6" in [new-server.md](new-server.md).
- **The emails need the email service**: the `SHOP_MAIL_…` settings in [texts-and-emails.md](texts-and-emails.md). They
  go to the email addresses of the owners' staff accounts.
- **How long an answer may take** before it counts as slow is the setting `SHOP_WATCH_SLOW`: 3 seconds when it is not
  set. It is written like `PT5S` for 5 seconds. Restart the server after changing it.
- **When the server is down, it cannot say so.** The watch runs inside the server. A monitor outside it must ask the
  health address `/actuator/health` every minute or so. It answers `{"status":"UP"}` while the server and its database
  work; otherwise it answers with an error, or not at all, and the monitor tells the owners. That monitor comes with the
  live server, in phase 5.
- **Several servers** may run the shop at once: they keep one list of problems, and only one of them emails at a time.
