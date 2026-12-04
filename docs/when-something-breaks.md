# When something breaks

How the shop's server notices that something went wrong, how the owners hear of it, and what to do. For the owner, and
for whoever looks after the server.

## What the server watches

The server keeps watch over itself, and every 15 seconds it looks at what it noticed:

- **Failures**: anything the server writes in its log as an error, such as an order it could not save because the
  database was away for a moment.
- **Slow answers**: a page or a request that took more than 3 seconds. A shopper who waits that long often leaves.
  Photos and films, files people send in (such as a film for a product) and the health check are not timed: they take as
  long as the person's line is slow.
- **Failures in pages**: something that went wrong in a page of the shop, in a shopper's browser or while the server
  made the page, such as a button that does nothing because the code of the page failed. The page tells the server of
  it. A lost connection, a newer version of the shop that came online, and the add-ons of a browser are not told of:
  they are nothing to fix.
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
| A page fails | The owners hear of it once it happened 3 times: one browser can be odd, such as a very old one. The email says which failure, which page, and where in the files of the shop. What the page said is only on the Problems page, because anyone can send it. |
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
  email and web addresses, internet (IP) addresses, the long IDs of the server, and anything in quotes. Where it
  happened is the kind of request, such as `POST /api/shop/orders/{number}/cancel`, never a real order number.
- The server's own log keeps the whole message, on the server only.
- **From a page**, the server takes only the name and words of the failure (at most 500 letters, blanked out like the
  rest), the kind of page, such as `/p/:slug` (never which product or which order), and up to 8 places in the files of
  the shop. A page tells of at most 5 failures each visit. The server takes at most 4 KB each time, 10 a minute from one
  internet address and 60 a minute in all. It holds the addresses only for that minute, to count them, and writes none
  down.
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
  takes so little, and so few (see above).
- **The emails need the email service**: the `SHOP_MAIL_…` settings in [texts-and-emails.md](texts-and-emails.md). They
  go to the email addresses of the owners' staff accounts.
- **How long an answer may take** before it counts as slow is the setting `SHOP_WATCH_SLOW`: 3 seconds when it is not
  set. It is written like `PT5S` for 5 seconds. Restart the server after changing it.
- **When the server is down, it cannot say so.** The watch runs inside the server. A monitor outside it must ask the
  health address `/actuator/health` every minute or so. It answers `{"status":"UP"}` while the server and its database
  work; otherwise it answers with an error, or not at all, and the monitor tells the owners. That monitor comes with the
  live server, in phase 5.
- **Several servers** may run the shop at once: they keep one list of problems, and only one of them emails at a time.
