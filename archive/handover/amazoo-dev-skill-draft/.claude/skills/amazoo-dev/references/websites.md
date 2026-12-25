# The websites: pages, calling the server, styles, everybody

One Angular workspace in `frontend/` with three projects: `shop` (the shop, rendered on the server first), `admin` (the
admin website for the owner and the staff) and `ui` (shared by both, imported as `'ui'`).

## Contents

1. A page or a part of a page
2. Calling the server
3. Rendered on the server first
4. Routes
5. Styles and movement
6. Everybody can use it
7. Size of the first download
8. Running the websites alone

## 1. A page or a part of a page

Model: `frontend/projects/shop/src/app/alerts/list.ts`. Standalone components with the template and styles inline:

```ts
import { Component, inject, signal } from '@angular/core';
import { type AlertRow } from 'ui';

import { Alerts } from '../core/alerts';

/** On the account page: the texts the shopper asked for that have not gone yet, each with "Stop". */
@Component({
  selector: 'shop-alert-list',
  template: `
    @if (alerts.rows().length) {
      <section class="panel" aria-labelledby="texts" animate.enter="rise">
        <h2 id="texts" class="h">Texts you asked for</h2>
        <ul>
          @for (row of alerts.rows(); track row.variant) {
            <li>{{ row.name }} <button class="lk" type="button" (click)="stop(row)">Stop</button></li>
          }
        </ul>
      </section>
    }
  `,
  styles: `
    .lk {
      min-width: var(--tap);
    }
  `,
})
export class AlertList {
  protected readonly alerts = inject(Alerts);
  protected readonly stopping = signal<number | null>(null);
  ...
}
```

- State in signals (`signal`, `computed`, `linkedSignal`), templates with `@if`, `@for (...; track ...)`, `@let`.
  Selectors start with `shop-` or `admin-`.
- Types of what the server sends come from `'ui'` (generated `api.types.ts`); never write them by hand. If a type is
  missing, the contract is old: SKILL.md section 5.
- Every text on a page is plain English for shoppers in India: short sentences, "Rs." only in texts to phones, money
  shown with `'ui'`'s rupees helpers, dates and times for `en-IN` in `Asia/Kolkata`.
- A unit test sits next to the code as `*.spec.ts` when there is logic worth testing (sums of what is shown, dates,
  what a page does with an answer). `npm test` runs them.

## 2. Calling the server

Each website has services in its `core/` folder: the shop's `frontend/projects/shop/src/app/core/` (`api.ts`, `cart.ts`,
`orders.ts`, `reviews.ts`, ...), the admin website's `frontend/projects/admin/src/app/core/server.ts`.

- Services are classes with `@Service()` from `@angular/core` and `inject(...)`.
- The shop's `Api.get<T>(path)` keeps answers for a minute (going back is immediate), `prepare(path)` loads early what
  will probably be asked next, and `tell(path, what)` sends something nobody waits for. What the page was made from on
  the server travels with the page, so the browser does not ask again.
- A refused request throws `Refused(status, message)` with the server's sentence (`detail`). Show that sentence to the
  person, near the field when the answer names one (`fields`).
- Changes are sent as JSON with a key of their own (`newKey()` from `core/lists.ts`, because `crypto.randomUUID()` is
  missing on a phone that opens the laptop over http), the same key when the same change is sent again, so a double
  press or a lost answer never counts twice.
- Never work out a price, a total, a delivery charge or a refund in the browser: show what the server sent.

## 3. Rendered on the server first

Every shop page is made on the server (`app.routes.server.ts`: `RenderMode.Server` for all paths), so its text can be
read before any script has loaded. Code that runs while the page is made must not touch the browser:

- Use `afterNextRender(() => ...)` or `afterRenderEffect(...)` for anything with `window`, `document`, `localStorage`,
  sizes on the screen or timers; or check `isPlatformBrowser(inject(PLATFORM_ID))`.
- The server side reaches the API at `API_BASE`; in the browser it is the same address as the website.
- A page that looks different once the browser takes over makes the content jump: render the same thing on both
  sides, then add the browser-only parts.

## 4. Routes

Routes are in `app.routes.ts` of each website and load their page lazily:

```ts
{
  path: 'wishlist',
  loadComponent: () => import('./wishlist/page').then((m) => m.WishlistScreen),
  title: titled('Wishlist'),
},
```

Admin routes have guards for the roles (`frontend/projects/admin/src/app/core/guards.ts`) that match the server's rules
in `staff/StaffSecurity.java`; the server's rule is the one that counts.

## 5. Styles and movement

- Shared styles: `frontend/projects/ui/src/styles/` (`tokens.css` colours and sizes, `base.css`, `controls.css`,
  `motion.css`). Use the classes there before writing new ones: `panel`, `btn p` (main button), `btn s` (second
  button), `lk` (a button that looks like a link), `h` (heading), `m` (quiet text), `err` (an error), `unseen` (for
  screen readers only).
- Use the variables, never fixed colours: `var(--ink)`, `var(--line)`, `var(--acc)`, `var(--tap)` (smallest size to
  press), `var(--radius)`. Each colour works in light and dark (`ui/theme`).
- Movement: times and curves only from `motion.css` (`var(--t-move)`, `var(--t-fade)`, `var(--ease)`, ...), 150 to 300
  ms, entering with `animate.enter="rise"` and leaving with `animate.leave="going"` as the pages around do. A price
  never moves or counts up. Everything stands still for people whose device asks for less movement
  (`prefers-reduced-motion`); the browser tests check it.
- Product photos and films stand on a coloured stage, never on white.

## 6. Everybody can use it

The browser tests check every page with axe for WCAG 2.2 AA, and check size and movement themselves:

- Nothing to press is smaller than 44 pixels (`var(--tap)`), with space between neighbours.
- Every page works at 360 pixels wide (phone) and 1280 (laptop), without sideways scrolling, with long words and
  larger letters.
- One `h1` per page, focusable with `tabindex="-1"`, so moving between pages tells screen readers where they are.
- What changes without a new page (added to the cart, saved, an error) is said in an element with `role="status"` or
  `role="alert"`.
- Every field has a visible label; errors say what to do and are tied to their field (`aria-describedby`).
- Everything works with the keyboard alone, in a sensible order, with a visible focus ring.
- Pictures have an `alt` text that says what is in them, or `alt=""` when they only decorate.

## 7. Size of the first download

`angular.json` sets the budgets: the shop warns at 420 kB and fails at 500 kB for the first download, the admin website
at 400 kB and 500 kB, each component's styles at 8 kB and 12 kB. New pages load lazily (section 4), and a heavy part of
a page waits with `@defer`. Check with `npx ng build shop` (or `admin`).

## 8. Running the websites alone

The whole shop runs with `node infra/local/start.mjs` (SKILL.md section 1). While changing only a website, its
development server rebuilds on every save and sends `/api` to the running server on port 8080 (`proxy.conf.json`):

- `npm start` serves the shop on http://localhost:4200,
- `npm run admin` serves the admin website on http://localhost:4201.

They need the ports free: stop `start.mjs` first (or use it alone). The browser tests run against `start.mjs`, not
against these.
