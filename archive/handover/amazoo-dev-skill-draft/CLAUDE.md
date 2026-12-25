# Amazoo

An online shop for India: cash on delivery, and online payment through Razorpay. Two Angular websites (the shop and
the admin website) and one Java server with PostgreSQL. [README.md](README.md) tells a person how to start it; this
file tells Claude Code, and any developer, how to work in it.

Step-by-step recipes (start the shop, choose and run tests, add an endpoint or a migration, write the contract again,
tick the progress table, prepare a commit) are in the project skill
[.claude/skills/amazoo-dev/SKILL.md](.claude/skills/amazoo-dev/SKILL.md).

## Where things are

| Folder | What it holds |
| --- | --- |
| `backend/` | One Spring Boot program (Java 21). Each module is a package in `app.shop` (Spring Modulith). |
| `backend/src/main/java/app/shop/storefront` | Every endpoint of the shop website (`/api/shop/...`). It keeps nothing itself and asks the modules. |
| `backend/src/main/java/app/shop/backoffice`, `staff` | Endpoints of the admin website (`/api/admin/...`, `/api/staff/...`), staff sign-in, roles and the log. |
| `backend/src/main/java/app/shop/platform` | Shared ground: errors (`Refused`, `NotFound`), money (`Rupees`), the shop's security rules. |
| `backend/src/main/resources/db/migration` | Database changes, as numbered Flyway files `V<number>__<words>.sql`. |
| `backend/openapi.json` | The written contract between server and websites. Generated, never edited by hand. |
| `frontend/projects/shop` | The shop website. Every page is rendered on the server first (Angular SSR). |
| `frontend/projects/admin` | The admin website for the owner and the staff. |
| `frontend/projects/ui` | Shared by both websites, imported as `'ui'`: styles, icons, money, and `api.types.ts` (generated from the contract). |
| `frontend/e2e` | Playwright tests of the whole shop in Chrome, phone and laptop size. |
| `infra/local/start.mjs` | Starts everything on one computer. `infra/server/` runs it on a server with Docker. |
| `docs/` | Documents for the owner. `PROGRESS.md` is the progress table; `reports/` holds the phase summaries. |

## Commands

| What | Command | Run in |
| --- | --- | --- |
| Start the whole shop | `node infra/local/start.mjs` (or double-click `start.cmd`) | repo root |
| Server tests (about 5 min) | `./mvnw verify`, one class: `./mvnw -q test -Dtest=WishlistTests` | `backend` |
| Website unit tests (about 1 min) | `npm test` | `frontend` |
| Browser tests (about 20 min) | `npm run e2e`, one file: `npx playwright test e2e/cart.spec.ts` | `frontend` |
| Contract, after the server's answers changed | `./mvnw -q test -Dtest=ContractTests -Dcontract=write` | `backend` |
| Website types, after the contract changed | `npm run types` | `frontend` |
| Progress table | `node docs/progress.mjs`, check only: `node docs/progress.mjs --check` | repo root |
| Checks before a commit | `node .claude/skills/amazoo-dev/scripts/preflight.mjs` | repo root |

On Windows, run `./mvnw` from Git Bash or use `mvnw.cmd`. The shop runs at http://localhost:4200, the admin website at
http://localhost:4201, the server at http://localhost:8080. Its data (database, photos, logs) is in `.local/`.

GitHub runs everything on every push to `main` ([.github/workflows/checks.yml](.github/workflows/checks.yml)): server
tests, the types check, website unit tests, browser tests, the Docker images and a backup test.

## Rules of the code

Most of these are enforced by a test; the others are the owner's wishes.

- **The server works out every price.** Money is a `BigDecimal`, sent as text ("599.00"). Websites only show it.
- **Modules keep to their doors.** A module uses only the public types in another module's own package
  (`ModulesTests`). Don't make two modules need each other.
- **The server is closed by default.** GETs under `/api/shop/**` are open; a shop POST, PUT or DELETE is refused until
  it is listed in `platform/Security.java`, in its `permitAll` rules and its CSRF list. On the admin website
  (`staff/StaffSecurity.java`) every change needs a role rule, and pages with shoppers' details or money need their
  role even to read.
- **No two types in the contract share a simple name** (`ContractTests`): give nested records distinct names.
- **The database changes only through a new numbered migration.** A migration that is on `main` is never edited. Use
  the next free number, and agree on numbers first when other work in progress adds migrations too.
- **Personal data is listed.** A new column about a person goes into `docs/personal-data.md` and the privacy page, and
  goes away when an account is deleted.
- **Texts to phones are registered templates** (DLT): their words are in `messages/SmsText.java`, in plain characters
  ("Rs.", not "₹"), with no links.
- **Animations** take their times and curves from `frontend/projects/ui/src/styles/motion.css`, last 150 to 300 ms,
  never move a price, and are off for people who ask their device for less movement.
- **Everybody can use every page:** nothing to press smaller than 44 pixels, every page works at 360 pixels wide, in
  light and dark, and passes WCAG 2.2 AA (the browser tests check with axe).
- **The shop's first download stays small** (warning at 420 kB, set in `angular.json`): new pages load lazily, heavy
  parts use `@defer`.
- **Sample products stand on colour:** their photos and films use a coloured stage, never white.
- **No secrets and no real people in the repository:** no keys, passwords, real phone numbers or e-mail addresses, and
  no paths of someone's computer. Test data uses `example.com` and made-up numbers such as +91 98000 00001. Server
  settings live in the server's own `.env`. The shop has no web address of its own yet: don't write one in.

## How the code is written

- **Plain words.** Comments, documents, page texts, test names and commit messages are written in plain everyday
  English for the owner, who is not a programmer: say what happens for the shopper or the staff, not the technique.
  Match the code around you.
- **Server:** records for answers and requests, `JdbcClient` with plain SQL, `@Transactional` where several writes
  belong together, every package `@NullMarked`. Tests start the whole shop with its own database (`@ShopTest`) and
  call it through `MockMvcTester`.
- **Websites:** standalone Angular components with inline templates, signals, `@if`/`@for`, services with
  `@Service()`, types of the server's answers from `'ui'`. Code that needs the browser checks `isPlatformBrowser` or
  runs in `afterNextRender`.
- **Commit messages:** what changed, for whom, in one or two plain sentences, ending with the step in brackets, such as
  "(phase 7B-2)". A commit that only ticks the progress table starts with "Progress:".

## Working in this folder

- **Other work may be in progress here**, from people or other Claude sessions. Change only the files of your task,
  stage files by name, and never run `git add -A`, `git stash`, `git reset --hard`, `git checkout .` or `git clean`.
- **Commit and push only when asked.** Commit with the repository's noreply identity, without changing git config:
  `git -c user.name=ayushsaha56789-star -c user.email=ayushsaha56789-star@users.noreply.github.com commit ...`
- **One heavy job at a time.** The laptop has little free memory: don't run Maven, the browser tests and an Angular
  build together.
- **Leave `.local/` alone.** Deleting it, or resetting the database, throws away the laptop's shop data; only do it
  when asked.
- **Line endings:** the repository stores LF; a Windows checkout may show CRLF. Compare files with git, not byte by
  byte.
- **Never commit** `.claude/settings.local.json`, `.env` files or `.local/`.
- **Tick a line of `docs/PROGRESS.md` only when it works** in the running shop or in a test. A line marked **(you)** is
  the owner's own step: tick it only when the owner has done it.
