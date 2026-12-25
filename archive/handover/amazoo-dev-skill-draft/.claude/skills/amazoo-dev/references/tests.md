# Tests: commands, helpers, and why they fail

## Contents

1. Commands
2. Browser tests: how they are written
3. The helpers
4. Numbers the tests rely on
5. Why a test fails
6. On GitHub

## 1. Commands

| What | Command | Folder | Time |
| --- | --- | --- | --- |
| All server tests | `./mvnw verify` | `backend` | 4 to 5 min |
| One server class, one test | `./mvnw -q test -Dtest=WishlistTests`, `-Dtest=WishlistTests#aBrowserWithoutAWishlistHasAnEmptyOne` | `backend` | about 1 min |
| Contract check only | `./mvnw -q test -Dtest=ContractTests` (`-Dcontract=write` writes it) | `backend` | about 1 min |
| Module rules only | `./mvnw -q test -Dtest=ModulesTests` | `backend` | seconds |
| Website unit tests (shop, admin, ui) | `npm test` | `frontend` | about 1 min |
| Types fit the contract | `npm run types && git diff --exit-code projects/ui/src/lib/api.types.ts` | `frontend` | seconds |
| Both websites build | `npm run build` | `frontend` | a few min |
| All browser tests | `npm run e2e` | `frontend` | 20 to 25 min |
| One browser file | `npx playwright test e2e/cart.spec.ts` | `frontend` | |
| Only one screen size | add `--project=laptop` or `--project=phone` | `frontend` | |
| One browser test by name | add `-g "part of its name"` | `frontend` | |
| A file that changes the shop | `npx playwright test e2e/catalogue.spec.ts --no-deps` | `frontend` | |

- On Windows run `./mvnw` from Git Bash, or `mvnw.cmd`. The server tests start their own PostgreSQL, so nothing needs
  to run first; videos need `ffmpeg` on the path.
- The browser tests use the installed Chrome (`channel: 'chrome'`). They start the whole shop with
  `node ../infra/local/start.mjs --no-browser`, or reuse one that already runs on port 4200. A reused shop is the
  build it was started with: after a code change, stop it and let the tests start it, or restart it yourself.
- `catalogue.spec.ts` changes what shoppers see (a sale for a moment), so in a full run it waits for all other files
  ("phone, after the shop", "laptop, after the shop"). Alone, give it `--no-deps`, or every other test runs first.
- On this laptop three browser workers run at once and nothing is retried; on GitHub two workers, one retry.
- Long runs belong in the background, one heavy job at a time (Maven, the browser tests and an Angular build each
  want most of the memory).

## 2. Browser tests: how they are written

Every file imports the shop's own fixture, not Playwright's:

```ts
import { expect, heading, open, test, usableByEverybody } from './test';
import { MUG, addMug } from './buying';

test('the cart page shows what was put in it', async ({ page }) => {
  await addMug(page);
  await open(page, '/cart');
  await expect(heading(page)).toHaveText('Cart');
  await expect(page.getByText(MUG).first()).toBeVisible();
  await usableByEverybody(page);
});
```

- The fixture fails a test on every console error or warning the page gives. When a message is part of the test (a
  refused request the page shows), allow exactly that one: `test.use({ expected: /422/ })`.
- Every test runs on a phone (360 by 740, touch) and a laptop (1280 by 800) at the same time against the same shop.
  Use a fresh phone number per test (`newNumber()`), and where both sizes count the same stock, a colour of their own
  (`own(testInfo, 'Pink', 'Blue')`).
- Find things the way people do: `getByRole`, `getByLabel`, `getByText`, with the words on the page. No CSS classes
  or test ids.
- Test names say what a person gets, in plain words ("a guest can send back a parcel within 7 days").

## 3. The helpers

`frontend/e2e/test.ts`:

| Helper | What it does |
| --- | --- |
| `open(page, path)` | opens a page and waits until it can be used |
| `heading(page)` | the page's `h1` |
| `usableByEverybody(page)` | axe checks for WCAG 2.2 A and AA, after movement has stopped |
| `bigEnoughToPress(page)` | everything to press is at least 44 pixels |
| `fitsTheScreen(page)` | nothing sticks out sideways |
| `wideLetters(page)` | the page still works with wider letters, as on Linux |
| `watchMovement(page)`, `seenMoving(page)` | records which elements moved, to check what may move |
| `stillness(page)` | waits until animations have finished, before measuring colours or places |

`frontend/e2e/buying.ts`: `MUG` (the chai mug's name), `addMug` (puts the mug in the cart from the home page and gives
back which variant it was), `putInCart`, `cartTab`, `yours` (the "Your order" box), `placeOrder`, `box(page, label)`,
`stateBox`, `fillIn(page, number)` (the delivery details), `order(page, number)` (a whole order, gives back its
number), `confirming`, `inbox` and `useCode` (the laptop's test inbox for sign-in codes), `newNumber`, `shown(number)`
(as the page writes it), `own`, `stockDesk` and `restock` (stock through the admin website).

`frontend/e2e/admin.ts`: `ADMIN` (http://localhost:4201), `asSampleOwner(page)` (signs in as the sample owner),
`codeFor(letters)` (the code a phone app would show).

## 4. Numbers the tests rely on

These come from the sample settings (`V1__catalogue_price_stock_delivery.sql`) and the sample products:

- The chai mug costs Rs. 249.00 (Pink). Delivery costs Rs. 49 and is free from Rs. 499: one mug is 249 + 49 = 298,
  two mugs are 498 + 49 = 547, three are 747 with free delivery.
- At most 9 of one thing per order. Cash at the door up to Rs. 5,000; above that only online payment.
- Each sample variant starts with 25 in stock (`SAMPLE_LEFT`).

A test that changes one of these settings must put it back, or tests running at the same time break.

## 5. Why a test fails

| What you see | Why | What to do |
| --- | --- | --- |
| A test passes alone and fails in the full run | Another test changed shared data (stock, a setting, a price) at the same time | Use a fresh number or a colour of your own; put settings back |
| An axe failure about colour contrast, only sometimes | Measured while something was still fading in | Call `stillness(page)` first (`usableByEverybody` does) |
| Fails only on GitHub, about size or wrapping | Linux letters are wider; the machine is slower | Check with `wideLetters(page)`; let lines wrap; never depend on exact widths |
| A timeout on GitHub only | The server there is slower; a first video or PDF takes longer | Wait for what the person would see, not for a fixed time |
| `net::ERR_NETWORK_IO_SUSPENDED` or many failures at once | The laptop slept during the run | Not the code: keep the laptop awake and run the failed files again |
| Old behaviour although the code changed | The tests reused a shop that was started before the change | Restart `start.mjs` |
| "Port 4200 is in use" | The shop already runs, or another session's tests run | Reuse it, or wait; don't stop someone else's run |
| The console fixture fails on a message | The page logged an error or warning | Fix the cause; allow it with `test.use({ expected })` only when it is meant |
| Server tests: `ContractTests` | The contract is old, or two records share a name | SKILL.md section 5 |
| Server tests: Flyway | A migration on `main` was edited, or two share a number | Restore it; write a new one |
| Everything is slow, the laptop freezes | Several heavy jobs at once | Stop one; run them one after another |

When a failure is not yours (it fails on `main` too, or it is the laptop sleeping), say so with the output; don't
change a test to make it pass.

## 6. On GitHub

`.github/workflows/checks.yml` runs on every push to `main`, about 20 minutes in all:

| Job | Steps |
| --- | --- |
| `server` | Java 21, `ffmpeg`, `./mvnw verify` |
| `websites` | `npm ci`, "The types fit the server", `npm test`, "The whole shop in a browser" (`npm run e2e`) |
| `images` | builds the three Docker images |
| `backups` | a backup made, sent away and brought back to life |

- See the newest runs: `gh run list --branch main --limit 3`; follow one: `gh run watch <id>`.
- Read only what failed: `gh run view <id> --log-failed`.
- The browser tests' report is kept as the artifact `browser-tests`: `gh run download <id> -n browser-tests`, then
  open its `index.html`.
