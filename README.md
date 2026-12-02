# The shop

An online shop for India: search in your own words, the price at your door, short product videos, cash on delivery.
Angular websites, one Java server, PostgreSQL. The full plan is in [docs/amazoo-architecture.pdf](docs/amazoo-architecture.pdf).

## Start it on your computer

You need [Node.js 24](https://nodejs.org) and [Java 21](https://adoptium.net). Nothing else: the database comes with the
program, and Docker is not needed.

- **Windows:** double-click `start.cmd`.
- **Any system:** `node infra/local/start.mjs`

The first start builds everything and takes a few minutes. Then:

| What | Where |
| --- | --- |
| Shop | http://localhost:4200 |
| Admin website | http://localhost:4201 |
| Server | http://localhost:8080/api/shop |

For the product videos the server also needs [ffmpeg](https://ffmpeg.org/download.html) on its path. Without it
everything else works and no product has a video; the Docker image of the server brings its own.

Ctrl+C stops everything. All data of your computer (database, photos, logs) is in `.local/`, which never goes into git.
Delete that folder to start again with fresh sample products.

## Signing in to the admin website

Staff sign in with a password and then a six-digit code from an app on their phone (Google Authenticator, Microsoft
Authenticator, 2FAS or any other). On your computer the button "Sign in as the sample owner" skips both; it only exists
on http://localhost.

- **The first account.** While nobody has one, the server writes a code into its log: "To make the first account, open
  it and type this code". Open the admin website, type the code, your name, e-mail address and a password, then scan the
  square with the phone app. Keep the 8 spare codes somewhere safe: each one works once, in place of the phone.
- **Everybody else** gets a link from an owner on the page "Staff". It works once, for 3 days.
- **Who may do what.** Owners may do everything, and only they see the staff and the log. "Products and stock" and
  "Prices" may change only those. Every change is written into the log, which can only grow.
- **On a server**, `SHOP_STAFF_KEY` in `.env` locks the secrets of the phone apps in the database. Make it once with
  `openssl rand -base64 32` and keep a copy somewhere safe: without it, everybody has to set up the phone app again.
- **An owner who lost both password and phone**: put their e-mail address into `SHOP_STAFF_RESCUE` in `.env`, start the
  server again, read the link with `docker compose logs backend`, and then empty `SHOP_STAFF_RESCUE` again.

## What is where

| Folder | What it holds |
| --- | --- |
| `frontend/projects/shop` | The shop website. Every page is finished on the server, so it can be read before any script has loaded. |
| `frontend/projects/admin` | The admin website for the owner and the staff. |
| `frontend/projects/ui` | What both websites share: colours, animations, buttons, icons, the types of the server's answers. |
| `frontend/e2e` | Tests of the whole shop in a real browser. |
| `backend` | The server: one Spring Boot program, one package per module in `app.shop`. |
| `infra/local` | Starts everything on one computer. |
| `infra/server` | Starts everything on a server with Docker. |
| `docs` | The plan. |

## Tests

| What | Command | In |
| --- | --- | --- |
| Server | `./mvnw verify` | `backend` |
| Websites | `npm test` | `frontend` |
| The whole shop in Chrome, phone and laptop size, light and dark, with the WCAG 2.2 AA checks | `npm run e2e` | `frontend` |

All of them run on GitHub on every change ([.github/workflows/checks.yml](.github/workflows/checks.yml)).

When an answer of the server changes, write the contract and the types again; the tests fail until you do:

```
cd backend   && ./mvnw -q test -Dtest=ContractTests -Dcontract=write
cd ../frontend && npm run types
```

## Rules of the code

- **The server works out every price.** Money is an exact decimal, sent as text ("599.00"). Browsers only show it.
- **A module only uses what another module offers in its own package.** `ModulesTests` refuses anything else.
- **The database changes only through numbered files** in `backend/src/main/resources/db/migration`. A file that has
  been released is never edited.
- **Every animation takes its time and curve from `motion.css`**, lasts 150 to 300 ms, never moves a price, and is off
  for people who ask their device for less movement.
- **Nothing to press is smaller than 44 pixels**, and every page works at 360 pixels width.
- **No password, key or address of a person goes into this repository.** Settings of a server are in its own `.env` file.

## The private test website

On a server with Docker, with two addresses pointing to it:

```
cd infra/server
cp .env.example .env      # and fill it in
docker compose up -d --build
```

It is closed with a test password and tells search engines to stay away.
