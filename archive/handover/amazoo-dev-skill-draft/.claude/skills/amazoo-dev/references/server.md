# The server: endpoints, rules, data, tests

One Spring Boot program in `backend/` (Java 21, Spring Modulith, PostgreSQL through Flyway and `JdbcClient`). Each
module is a package in `app.shop`; its public classes in that package are its door, everything else stays inside.

## Contents

1. A module's logic
2. An endpoint
3. Errors
4. Opening the door: the security rules
5. A server test
6. Migrations
7. Sample data
8. Texts to phones and e-mails
9. Personal data
10. Settings and secrets

## 1. A module's logic

Model: `wishlist/Wishes.java`. A public class with `@Service`, a package-private constructor, records nested in it for
what it gives back, plain SQL through `JdbcClient`:

```java
@Service
public class Wishes {

    /** One saved thing: a product in one colour, ... */
    public record Wish(long product, String colour, String size, BigDecimal price, Instant saved) {}

    private final JdbcClient jdbc;

    Wishes(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Whether the owner has a wishlist, empty or not. */
    public boolean has(UUID owner) {
        return jdbc.sql("select exists (select 1 from wishlist where owner = :o)")
                .param("o", owner)
                .query(Boolean.class)
                .single();
    }
}
```

- Lists: `.query((rs, n) -> new Wish(...)).list()`; maybe one: `.query(Long.class).optional()`; writes: `.update()`.
- `@Transactional` on a method whose writes belong together (an order and its stock, a move between cart and
  wishlist). A change that may be sent twice carries a key (`UUID key`) so that it counts once.
- Money is `BigDecimal` with two decimals; `platform/Rupees` writes it for people. The server works out every price,
  total, delivery charge and refund; the websites only show what it sends.
- Every package has a `package-info.java` with `@NullMarked`; a value that may be missing is `@Nullable`
  (`org.jspecify.annotations`).
- Another module is used only through its public class (`Catalogue`, `Prices`, `Carts`, `Stock`, ...). `ModulesTests`
  fails when code reaches inside another module or when two modules need each other. To tell other modules that
  something happened without needing them, publish an event, as the modules around you do.

## 2. An endpoint

Model: `storefront/WishlistController.java` (shop) or a controller in `backoffice/` (admin website).

```java
/** What this endpoint is for, in plain words. */
@RestController
@RequestMapping("/api/shop/wishlist")
class WishlistController {

    /** What the website sends: say what each field means. */
    record WishChange(@Nullable String colour, @Nullable String size, @Nullable Boolean saved, @Nullable UUID key) {}

    private final Wishes wishes;

    WishlistController(Wishes wishes) {
        this.wishes = wishes;
    }

    @GetMapping
    WishlistPage wishlist(HttpServletRequest request) { ... }

    @PutMapping("/{slug}")
    WishlistPage save(@PathVariable String slug, @RequestBody WishChange change, ...) {
        if (change.colour() == null || change.saved() == null || change.key() == null) {
            throw new Refused("saved", "A change says which colour, whether it is saved, and has a key of its own.");
        }
        ...
    }
}
```

- Classes and methods stay package-private; requests and answers are records. Answers the shop shares between
  endpoints live in `storefront/Views.java`.
- **Every record in the contract needs its own simple name**, across the whole server: `ContractTests` stops at a
  second `Row` or `Page`. Prefer names that say what it is (`WishlistPage`, `ReviewForm`).
- Fields that are `null` are left out of the JSON (the websites' types mark them optional). Money goes out as text
  ("249.00").
- A request takes JSON only (`@RequestBody` record). The shop's changes rely on that for their safety (section 4).
- After adding or changing an endpoint: write the contract and the types again (SKILL.md section 5).

## 3. Errors

`platform/Problems.java` turns exceptions into answers (problem details, with `detail` as the sentence to show):

| Throw | Status | Answer |
| --- | --- | --- |
| `new Refused("field", "Sentence for the shopper.")` | 422 | `detail` and `fields: {field: sentence}`, so the page marks the field |
| `new NotFound("Sentence.")` | 404 | `detail` |
| a failed `@Valid` check | 422 | "Please check the marked fields." with each field's sentence |
| an upload over the limit | 413 | "This file is too large." |
| anything else | 500 | "Something went wrong on our side. Please try again in a moment." (and the watch records it) |
| admin, not signed in | 401 | "Please sign in." |
| admin, no right to it | 403 | "Your account may not do this." (or "Please load the page again." for a stale token) |

Write each message as a full sentence that says what happened and what to do, in plain words.

## 4. Opening the door: the security rules

Both rule lists are read from the top; the first rule that fits decides, and the last rule refuses everything else.

**Shop (`platform/Security.java`).** Every GET under `/api/shop/**` is open. A POST, PUT or DELETE must be added in two
places, by its path (`*` for one path part):

1. a `.requestMatchers(HttpMethod.POST, "/api/shop/...").permitAll()` line before `.anyRequest().denyAll()`;
2. the list in `.csrf(c -> c.ignoringRequestMatchers(...))`, and the comment above it that says what is on the list.

The shop's changes need no CSRF token because they take only JSON (a form or plain text is turned away with 415, and a
browser asks first before sending JSON to another website, and we never say yes) and the shoppers' cookies are
SameSite=Lax. So keep the new endpoint JSON-only. A photo upload is the one exception and is sent as the file itself.

**Admin website (`staff/StaffSecurity.java`).** Paths `/api/staff/**` and `/api/admin/**`. Staff accounts have roles:
`OWNER` (has every role), `PRODUCTS`, `PRICES`, `PACKING`, `MONEY`, `ANSWERS`. In order:

| Paths | Who |
| --- | --- |
| `/api/admin/staff/**`, `log/**`, `shop-details`, `problems` | `OWNER` only |
| `/api/admin/orders/**` (any method) | `PACKING`; the invoice also `MONEY` |
| `/api/admin/returns/**` | reading `PACKING` or `MONEY`; refund details `MONEY`; other changes `PACKING` |
| `/api/admin/cash/**`, `/api/admin/payments/**` | `MONEY` |
| `/api/admin/complaints/**`, `/api/admin/reviews/**` | `ANSWERS` |
| any other GET under `/api/admin/**` | every signed-in staff member |
| changes to `prices/**`, `products/*/state` | `PRICES` |
| changes to `products/**`, `departments/**`, `stock/**`, `words/**`, `searches/**` | `PRODUCTS` |
| anything else | refused |

A new admin area that shows shoppers' names, numbers, addresses or money goes above the "any other GET" line with its
role. A change in a new area needs its own rule. Admin changes carry the CSRF token the admin website sends; tests add
`.with(csrf())`. Every change a staff member makes is written to the staff log in a plain sentence:
`log.write("complaint", c.id(), "Answered complaint " + c.shown() + ".")` with the staff module's `ActivityLog` (see
`backoffice/AnswerDesk.java`).

## 5. A server test

Model: `backend/src/test/java/app/shop/WishlistTests.java`. `@ShopTest` starts the whole shop with a PostgreSQL of its
own (any free port, data in `target/local`), the sample products, and the timed jobs switched off.

```java
/** What these tests are about, in plain words. */
@ShopTest
class WishlistTests {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Test
    void theHeartSavesAThingWithItsPrice() {
        var answer = mvc.put().uri("/api/shop/wishlist/chai-mug-320-ml")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"colour\":\"Pink\",\"size\":\"\",\"saved\":true,\"key\":\"" + UUID.randomUUID() + "\"}")
                .exchange();
        assertThat(answer).hasStatusOk();
        var list = json.readTree(answer.getResponse().getContentAsByteArray());
        assertThat(list.get("rows").get(0).get("price").asString()).isEqualTo("249.00");
    }
}
```

- Test names are sentences in camel case that say what the shopper or staff gets (`aBrowserWithoutAWishlistHasAnEmptyOne`).
- A refusal: `assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)` and the body contains the sentence.
- Keep the cookie a response gives (`answer.getResponse().getCookie("guest")`) and send it with the next request, as
  the `request(...)` helper in `WishlistTests` does.
- Admin: sign in as in `staff/SignedIn.java` or `backoffice/Admin.java` (session plus `.with(csrf())`).
- All tests share one database per run: create your own numbers, products or orders instead of counting what is there.
  Sample products to use: `chai-mug-320-ml` (Pink, 249.00), `cotton-kurta` (sizes), `everyday-shoes` (sizes).
- Code that depends on the time asks for the shop's `Clock` instead of calling `Instant.now()`, so a test can give it
  a clock of its own.
- Run one class: `./mvnw -q test -Dtest=WishlistTests`; one test: `-Dtest=WishlistTests#theHeartSavesAThingWithItsPrice`.
  Everything: `./mvnw verify` (about 5 minutes). Videos need `ffmpeg` on the path.

## 6. Migrations

- Folder `backend/src/main/resources/db/migration`, files `V<number>__<what_it_adds>.sql`, numbered without gaps.
  Next number: `ls backend/src/main/resources/db/migration | sort -V | tail -n 3`.
- Start with a comment that says why, in plain words. Use plain PostgreSQL: `text`, `bigint generated always as
  identity`, `timestamptz`, `numeric(12, 2)` for money, `check` constraints for allowed values, an index for every
  column you search by.
- Never edit a migration that is on `main`. Flyway stores each one's checksum and stops the server when a run one
  changes. To change a table again, add a new migration.
- Two pieces of work in progress must not take the same number. Agree on numbers first; if one lands before the
  other, renumber the one that has not landed yet.
- A migration runs on the laptop's database at the next start of `infra/local/start.mjs` and cannot be taken back
  there; start the shop with it only when it is final.

## 7. Sample data

On the laptop and in tests the shop fills itself with sample products (`local/SampleShop.java`, from
`resources/sample/products.json` and the photos and films in `resources/sample/media`). Every sample product has photos
and a film on a coloured stage, never on white. New sample data goes there, not into a migration. The sample owner
(`local/SampleOwner.java`) lets the admin website sign in without a phone app on the laptop.

## 8. Texts to phones and e-mails

- Texts and e-mails are written to the outbox (`messages` module) in the same transaction as the change, and sent
  afterwards; on the laptop they show in the "Test inbox".
- Every text is a registered template (India's DLT rules): its fixed words are in `messages/SmsText.java`; only the
  slots change (at most 30 characters each). Plain characters only ("Rs." not "₹"), no links, the shop's name from the
  settings (`{shop}`). A new kind of text needs a new template there, and the owner registers it later.
- `docs/texts-and-emails.md` lists every text and e-mail for the owner: keep it in step.

## 9. Personal data

A new column or table about a person (name, number, address, e-mail, what they wrote, photos) also:

1. goes into `docs/personal-data.md` (what, why, how long it is kept) and the privacy page of the shop;
2. is removed or made anonymous when an account is deleted: the modules' `forget(owner)` methods, called when a
   shopper leaves (`storefront/Leaving.java`);
3. is kept no longer than needed (the tidy job removes old rows).

## 10. Settings and secrets

- Settings are in `backend/src/main/resources/application.yaml`, each with a default for the laptop and an environment
  variable for the server (`${SHOP_...:default}`). The `local` profile runs the built-in PostgreSQL (port 5433, data in
  `.local/`), the test inbox, the sample shop and a pretend payment gateway.
- Keys and passwords come only from the server's own `infra/server/.env` (it never goes into git), never from the
  repository. The
  owner's settings that may change while the shop runs (delivery charge, cash limit, the shop's name) are in the
  `settings` module, changed on the admin website.
