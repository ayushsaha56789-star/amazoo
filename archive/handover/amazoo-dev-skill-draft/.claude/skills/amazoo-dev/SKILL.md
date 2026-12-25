---
name: amazoo-dev
description: How to work in the Amazoo shop repository (Angular shop, admin and ui projects; a Java Spring Boot server; PostgreSQL with Flyway). Covers starting the shop on this computer, choosing and running the right tests, adding or changing a server endpoint, adding a database migration, writing the contract (openapi.json) and the website types again, ticking the progress table and preparing a clean commit. Use it for any code change, bug fix, new page or feature, failing test or GitHub check, contract or types error, migration, progress tick or commit in this repository, even when the request does not name it, such as "add a field to the order page", "the checks are red on GitHub", "make an admin page for coupons" or "tick that line".
---

# Working in the Amazoo repository

CLAUDE.md at the root holds the rules of the code; this skill holds the recipes. Read only the reference you need:

- [references/server.md](references/server.md): endpoints, security rules, errors, SQL, migrations, server tests.
- [references/websites.md](references/websites.md): pages, calling the server, server-side rendering, styles,
  accessibility.
- [references/tests.md](references/tests.md): every test command, the browser-test helpers, and why tests fail.

## 0. Look before you change

1. Run `git status --short`. Files that are already changed may be somebody else's unfinished work (other Claude
   sessions share this folder): leave them alone unless they belong to your task.
2. Find the module. Each server module is a package in `backend/src/main/java/app/shop`:

   | Module | What it holds |
   | --- | --- |
   | `storefront` | Every endpoint of the shop website. Keeps nothing itself, asks the modules. |
   | `backoffice` | Endpoints of the admin website for products, prices, stock, orders, returns, cash, payments, reviews. |
   | `staff` | Staff accounts, sign-in with a phone app, roles, the log of who changed what, the admin security rules. |
   | `platform` | Shared ground: `Refused`, `NotFound`, `Rupees`, the shop's security rules (`Security.java`). |
   | `catalogue`, `price`, `stock` | Products and variants; what a thing costs now; how many are left. |
   | `search` | Search in normal words, and the searches that found nothing. |
   | `cart`, `wishlist`, `alerts` | Carts, wishlists, "tell me when it is back". |
   | `customer` | Shoppers: sign-in codes by text, accounts, signed-in browsers. |
   | `orders`, `delivery`, `papers` | Orders and returns; where we deliver and when; invoices and parcel labels (PDF). |
   | `payments` | Paying online on Razorpay's page, refunds, the daily match with the gateway. |
   | `messages` | Texts and e-mails waiting in the outbox; every text's words (`SmsText.java`). |
   | `complaints`, `reviews` | Complaints with their answers; reviews from real buyers. |
   | `media` | Photos and videos: checked, made smaller, stored. |
   | `settings` | What the owner may change: delivery charge, limits, the shop's name. |
   | `watch` | The server watching itself: failures, slow requests, a full disk. |
   | `local` | Laptop and tests only: the built-in PostgreSQL and the sample shop. |

3. Read the code around the change and its nearest test, and write like them: plain words in names, comments and
   texts, the same patterns.

## 1. Start the shop on this computer

From the repository root: `node infra/local/start.mjs --no-browser` (run it in the background; the first start takes
several minutes). It builds what changed, then starts the built-in PostgreSQL (port 5433, data in `.local/`), the server
(8080), the shop (http://localhost:4200) and the admin website (http://localhost:4201). Logs: `.local/server.log` and
`.local/website.log`.

- "Port 4200 is in use" means it already runs. It does not rebuild by itself: to see a code change, stop it and start it
  again. Someone may be using it (the owner looking at it, another session's browser tests), so ask or check first.
- A new migration is applied to the laptop's database at the next start, and cannot be taken back there. Start the shop
  with it only when the migration is final.
- On the laptop nothing is really sent: sign-in codes show in the "Test inbox" on the sign-in page, online payments go
  to a pretend gateway, and the admin website has "Sign in as the sample owner".

## 2. Choose and run tests

| You changed | Run | Time |
| --- | --- | --- |
| Server code | the module's test class: `cd backend && ./mvnw -q test -Dtest=WishlistTests`, then `./mvnw verify` once at the end | 5 min for all |
| What the server answers or takes | section 5 first, then the server and website tests | |
| A migration | `./mvnw verify` (every test database gets all migrations) | 5 min |
| Website code | `cd frontend && npm test`, and the browser tests of the pages you touched | 1 min + |
| Anything a shopper or the staff can see | the whole browser suite, `npm run e2e`, before handing over | 20 min |
| `docs/PROGRESS.md` | `node docs/progress.mjs --check` | seconds |

- `npm run e2e` reuses a shop that already runs on port 4200. After changing code, restart it first, or the tests check
  the old build.
- The browser tests use the installed Chrome. Don't run `npx playwright install`.
- Run long jobs in the background and one at a time: the laptop has little free memory.
- Report what ran and what it said. If you skipped something, say so.

## 3. Add or change a server endpoint

1. **Logic in its module**, as a public method of the module's public class (such as `Reviews` or `Wishes`), with plain
   SQL through `JdbcClient` and `@Transactional` where several writes belong together.
2. **The endpoint** in `storefront/<Thing>Controller.java` for the shop (`/api/shop/...`) or
   `backoffice/<Thing>Controller.java` for the admin website (`/api/admin/...`). Answers and requests are records
   nested in the controller, each with its own name across the whole server.
3. **Errors** are sentences for people: `throw new Refused("...")` (422) or `new NotFound("...")` (404).
4. **Open the door.** Shop: GETs under `/api/shop/**` are open; a POST, PUT or DELETE must be added to
   `platform/Security.java`, both to its `permitAll` rules and to its CSRF list, and take JSON only. Admin
   (`staff/StaffSecurity.java`, read from the top): orders, returns, cash, payments, complaints and reviews need their
   role even to read; any other GET is open to every signed-in staff member; a change needs a role rule, or it is
   refused.
5. **A test** in `backend/src/test/java/app/shop/...`: a class with `@ShopTest` that calls the endpoint through
   `MockMvcTester`, as the tests next to it do.
6. **The contract and types** again (section 5).
7. **The website** asks it through its core service (`frontend/projects/<site>/src/app/core/*.ts`) with types imported
   from `'ui'`.

Skeletons and details: [references/server.md](references/server.md).

## 4. Add a database migration

1. Take the next number: `ls backend/src/main/resources/db/migration | sort -V | tail -n 3`. If other work in progress
   adds migrations too, agree on the numbers first: two files with one number stop the server.
2. Name it `V<number>__<what_it_adds>.sql`, plain PostgreSQL, with a comment at the top saying why, in plain words.
3. Never edit a migration that is on `main`: it has run on databases already, and Flyway refuses to start when its
   checksum changes. Write a new migration that changes it.
4. A column about a person also goes into `docs/personal-data.md` and the privacy page, and must be removed when an
   account is deleted.
5. Run `./mvnw verify`.

## 5. Write the contract and the types again

Whenever an endpoint takes or answers something new (a record, a field, a path, a status), from the repository root:

```
cd backend && ./mvnw -q test -Dtest=ContractTests -Dcontract=write
cd ../frontend && npm run types
```

- Both files are generated (`backend/openapi.json`, `frontend/projects/ui/src/lib/api.types.ts`). Never edit them by
  hand, and commit them with the change. GitHub's step "The types fit the server" fails when `api.types.ts` is old.
- "Several types are called X": two records share a simple name. Rename one.
- When someone else's work changed the contract too, generate it again on the merged code instead of merging the JSON.
- Then `npm test` (or `npx ng build shop` / `npx ng build admin`) shows which pages the change breaks.

## 6. Change a website page

Pages are standalone Angular components in `frontend/projects/shop/src/app/<area>/` or
`frontend/projects/admin/src/app/<area>/`, with lazy routes in `app.routes.ts`. Shop pages are rendered on the server
first, so code that needs the browser must wait for it. Read [references/websites.md](references/websites.md) before
writing a page.

## 7. Tick the progress table

`docs/PROGRESS.md` lists each phase as `- [ ]` lines; the table at its top is generated from them.

1. Tick a line only when it works in the running shop or in a test. A line marked **(you)** is the owner's own step:
   tick it only when the owner has done it.
2. Change `- [ ]` to `- [x]` on that line. Don't reword lines.
3. Run `node docs/progress.mjs` (rewrites the table), then `node docs/progress.mjs --check`.
4. Commit the tick with the work, or alone as "Progress: ..." saying what is built now and what is still open.

## 8. Prepare a commit

1. Run the tests from section 2 for what you changed.
2. Run `node .claude/skills/amazoo-dev/scripts/preflight.mjs` from the root. It checks the staged files (or, with
   nothing staged, the changes in the folder): files that never belong in git, keys, real phone numbers, e-mail
   addresses and computer paths in added lines, the migration rules, the contract and the types together, the security
   lists for new shop endpoints, and the progress table. Fix each FAIL; read each WARN.
3. Stage by name (`git add -- <files>`) and look at `git diff --cached --stat`.
4. Write the message in plain words: what changed, for whom, ending with the step, such as "(phase 7B-2)". Add the
   attribution lines your session's instructions ask for.
5. Commit with the noreply identity from CLAUDE.md. Push only when asked; then GitHub's "Checks" run takes about 20
   minutes: `gh run list --branch main --limit 3`.

## When something fails

| What you see | Why | What to do |
| --- | --- | --- |
| `ContractTests`: the file differs | The answers changed, the contract was not written again | Section 5 |
| `ContractTests`: "Several types are called X" | Two records share a simple name | Rename one |
| `ModulesTests` fails | Code reaches into another module, or two modules need each other | Use the other module's public class, or move the code |
| 403 on a new shop endpoint | Not in `platform/Security.java` | Add it to `permitAll` and the CSRF list |
| 403 "Your account may not do this." on a new admin endpoint | No role rule in `staff/StaffSecurity.java` | Add one |
| GitHub: "The types fit the server" | `api.types.ts` is old | `npm run types`, commit it |
| The server does not start: Flyway checksum or version | A released migration was edited, or two share a number | Restore it, write a new one |
| A browser test fails on a console message | The test fixture fails every unexpected error or warning | Fix the cause; `test.use({ expected: /.../ })` only if it is meant |
| Browser tests fail only on GitHub | Linux has wider letters and a slower machine | Look at the run's `browser-tests` report; see references/tests.md |
| `net::ERR_NETWORK_IO_SUSPENDED` | The laptop slept during the run | Not the code: run the failed files again |
| Build warns about the budget | The shop's first download grew | Load the new part lazily or with `@defer` |
