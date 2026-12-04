package app.shop.watch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;

import app.shop.ShopTest;
import app.shop.settings.Settings;
import app.shop.watch.PageErrors.PageError;
import app.shop.watch.Watch.Kind;
import app.shop.watch.Watch.Problem;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * The failures the pages of the shop tell of: what is kept of them, what the owners hear, and how much anyone may send.
 * The owner of these tests is a new account of their own; every test is undone after it. Each test sends from
 * addresses of its own, as the server counts what each network sends in a minute, and hears it once a day.
 */
@ShopTest
@Transactional
class PageErrorsTests {

    private static final String OWNER = "page-owner@example.com";
    private static final String MAIN = "/main-QSB2SOWM.js:1:23456";
    private static final String CHUNK = "/chunk-7xO6-rjx.js:2:345";

    @Autowired
    Watch watch;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Settings settings;

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @BeforeEach
    void start() {
        Caught.listen();
        Caught.take();
        Caught.left();
        // only what each test makes: no problems, nothing that waits to be sent, and the disk not looked at
        jdbc.sql("delete from problem").update();
        jdbc.sql("update outbox_message set failed_at = now() where sent_at is null and failed_at is null").update();
        watch.diskLookedAt(Instant.now());
        long id = jdbc.sql("insert into staff (name, email) values ('Page owner', :email) returning id")
                .param("email", OWNER).query(Long.class).single();
        jdbc.sql("insert into staff_role (staff_id, role) values (:id, 'owner')").param("id", id).update();
    }

    /** A page tells the server of a failure, as the shop does, from this address: without a CSRF token. */
    private MvcTestResult told(String address, String body) {
        return mvc.post().uri("/api/shop/page-error").contentType(MediaType.APPLICATION_JSON).content(body)
                .with(request -> {
                    request.setRemoteAddr(address);
                    return request;
                })
                .exchange();
    }

    private String body(String what, String where, String lines, boolean made) {
        return json.writeValueAsString(new PageError(what, where, lines, made));
    }

    private record Sent(String subject, String body) {}

    /** The emails about problems the owner of the tests got, the first first. */
    private List<Sent> mails() {
        return jdbc.sql("select subject, body from outbox_message where purpose = 'problem' and recipient = :email"
                        + " order by id")
                .param("email", OWNER)
                .query((rs, n) -> new Sent(rs.getString("subject"), rs.getString("body")))
                .list();
    }

    private List<Problem> pages() {
        return watch.open().stream().filter(p -> p.kind() == Kind.PAGE).toList();
    }

    @Test
    void everyPageOfTheShopIsOnTheListOfTheServer() throws IOException {
        // the shop and the server are built apart, so the server has a list of its own
        var routes = Path.of("../frontend/projects/shop/src/app/app.routes.ts");
        assumeTrue(Files.exists(routes), "the files of the shop are not here");
        var pages = Pattern.compile("path: '([^']*)'").matcher(Files.readString(routes)).results()
                .map(path -> "/" + path.group(1)).toList();
        assertThat(pages).isNotEmpty();
        assertThat(Noticed.PAGES).containsAll(pages);
        // "/" also stands for the pages found another way, such as a department
        assertThat(pages).containsAll(Noticed.PAGES.stream().filter(page -> !page.equals("/")).toList());
    }

    @Test
    void onlyWhatFitsIsTakenOfWhatAPageTold() {
        var page = Noticed.page("TypeError: x is not a function", "/p/:slug", String.join("\n", MAIN,
                "https://amazoo.example/main-QSB2SOWM.js:1:2", "/main.js:1:2", CHUNK, "/chunk-34NZG23U.mjs:3:120",
                "/server.mjs:1:5", "/node_modules/zone.js:1:1", MAIN + " ravi@example.com", "    " + MAIN + "  "),
                false, Instant.EPOCH);
        assertThat(page.kind()).isEqualTo(Kind.PAGE);
        assertThat(page.what()).isEqualTo("TypeError in a page");
        assertThat(page.place()).isEqualTo("Page /p/:slug, in a shopper's browser");
        assertThat(page.sample()).isEqualTo(String.join("\n", "TypeError: x is not a function", "    at " + MAIN,
                "    at /main.js:1:2", "    at " + CHUNK, "    at /chunk-34NZG23U.mjs:3:120", "    at /server.mjs:1:5",
                "    at " + MAIN));
        // the name of a failure, and the number Angular gives its own; any other words are no name
        assertThat(Noticed.page("Error: NG0203: inject() must be called", "/", null, true, Instant.EPOCH).what())
                .isEqualTo("Error NG0203 in a page");
        assertThat(Noticed.page("NotAllowedError", "/", null, false, Instant.EPOCH).what())
                .isEqualTo("NotAllowedError in a page");
        for (var words : new String[] {"Call 98000 00000 now: Error", "TypeErrors: x", "typeError: x", "Error!", "",
                "PayTheFineNowError: x", "ShopClosedError"}) {
            assertThat(Noticed.page(words, "/", null, false, Instant.EPOCH).what()).isEqualTo("An error in a page");
        }
        var nothing = Noticed.page(null, null, null, true, Instant.EPOCH);
        assertThat(nothing.what()).isEqualTo("An error in a page");
        assertThat(nothing.place()).isEqualTo("A page, while the server made it");
        assertThat(nothing.sample()).isEqualTo("The page gave no words.");
        // the pattern of a page of the shop, never its address
        for (var route : new String[] {"/", "/**", "/orders/:number", "/complaints/new", "/p/:slug"}) {
            assertThat(Noticed.page("Error", route, null, false, Instant.EPOCH).place())
                    .isEqualTo("Page " + route + ", in a shopper's browser");
        }
        for (var route : new String[] {"/p/chai-mug-2", "https://amazoo.example/p/x", "/orders/AZ-2026-00042",
                "/search?q=ravi", "p/:slug", "/p/:slug/", "/Cart", "", "/your-orders", "/call-us-now/:to-pay"}) {
            assertThat(Noticed.page("Error", route, null, false, Instant.EPOCH).place())
                    .isEqualTo("A page, in a shopper's browser");
        }
        // the same words at the same place in the code are one problem, wherever they went from there
        var once = Noticed.page("TypeError: x", "/", MAIN, false, Instant.EPOCH);
        assertThat(Noticed.page("TypeError: x", "/", MAIN + "\n" + CHUNK, false, Instant.now()).key())
                .isEqualTo(once.key());
        assertThat(Noticed.page("TypeError: x", "/", CHUNK, false, Instant.EPOCH).key()).isNotEqualTo(once.key());
        assertThat(Noticed.page("TypeError: y", "/", MAIN, false, Instant.EPOCH).key()).isNotEqualTo(once.key());
        assertThat(Noticed.position("    at " + MAIN)).isTrue();
        assertThat(Noticed.position("    at app.shop.orders.Orders.place:12")).isFalse();
    }

    @Test
    void aFailureInAPageIsKeptWithoutWhatCouldBeAPersons() {
        assertThat(told("192.0.2.1", body("TypeError: Cannot read properties of undefined (reading 'phone') for"
                + " +919800000001, ravi@example.com", "/p/:slug", MAIN + "\nat Ve.place (https://amazoo.example/"
                + "main-QSB2SOWM.js?ravi@example.com:1:2)\n" + CHUNK, false))).hasStatus(HttpStatus.NO_CONTENT);
        // the server that makes the pages tells from inside the shop's own server
        assertThat(told("172.18.0.5", body("Error: NG0203: inject() must be called from an injection context. Find"
                + " more at https://angular.dev/errors/NG0203", "https://amazoo.example/orders/AZ-2026-00042",
                "/chunk-34NZG23U.mjs:3:120", true))).hasStatus(HttpStatus.NO_CONTENT);
        watch.look();
        assertThat(pages()).hasSize(2).anySatisfy(p -> {
            assertThat(p.what()).isEqualTo("TypeError in a page");
            assertThat(p.place()).isEqualTo("Page /p/:slug, in a shopper's browser");
            assertThat(p.sample()).isEqualTo("TypeError: Cannot read properties of undefined (reading '…') for +…,"
                    + " …@…\n    at " + MAIN + "\n    at " + CHUNK);
            assertThat(p.times()).isEqualTo(1);
        }).anySatisfy(p -> {
            assertThat(p.what()).isEqualTo("Error NG0203 in a page");
            assertThat(p.place()).isEqualTo("A page, while the server made it");
            // its words are blanked out like any other: the number of Angular is in "what"
            assertThat(p.sample()).isEqualTo("Error: NG…: inject() must be called from an injection context. Find"
                    + " more at …\n    at /chunk-34NZG23U.mjs:3:120");
        });
        // the same again is counted, in the same row: the server is heard each time
        assertThat(told("172.18.0.5", body("Error: NG0203: inject() must be called from an injection context.",
                "/orders/:number", "/chunk-34NZG23U.mjs:3:120", true))).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(told("172.18.0.5", body("Error: NG0203: inject() must be called from an injection context.",
                "/orders/:number", "/chunk-34NZG23U.mjs:3:120", true))).hasStatus(HttpStatus.NO_CONTENT);
        watch.look();
        assertThat(pages()).hasSize(3).filteredOn(p -> p.place().startsWith("Page /orders/:number")).singleElement()
                .satisfies(p -> assertThat(p.times()).isEqualTo(2));
    }

    @Test
    void theOwnersHearOfAFailureInAPageOnceThreeNetworksToldOfItWithoutItsWords() {
        var failure = body("TypeError: Cannot read properties of undefined (reading 'total')", "/cart",
                MAIN + "\n" + CHUNK, false);
        for (var i = 1; i <= 3; i++) {
            // a network is heard once a day: one person alone does not make the owners hear of a failure
            assertThat(told("192.0.2.2" + i, failure)).hasStatus(HttpStatus.NO_CONTENT);
            assertThat(told("192.0.2.2" + i, failure)).hasStatus(HttpStatus.NO_CONTENT);
            watch.look();
            var times = i;
            assertThat(pages()).singleElement().satisfies(p -> {
                assertThat(p.what()).isEqualTo("TypeError in a page");
                assertThat(p.times()).isEqualTo(times);
            });
            assertThat(mails()).hasSize(i < 3 ? 0 : 1);
        }
        assertThat(mails()).singleElement().satisfies(m -> {
            assertThat(m.subject()).isEqualTo(settings.shopName() + ": a problem on the server");
            assertThat(m.body()).contains("1. TypeError in a page\n   Where: Page /cart, in a shopper's browser\n"
                    + "   Happened 3 times, the last time at ", "\n1. What the page said is on the Problems page of the"
                    + " admin.\n    at " + MAIN + "\n    at " + CHUNK + "\n")
                    .doesNotContain("Cannot read", "undefined", "total");
        });
    }

    @Test
    void whatIsTooLargeOrNoJsonIsTurnedAway() {
        assertThat(told("192.0.2.3", body("TypeError: " + "x".repeat(PageErrors.LARGEST), "/", MAIN, false)))
                .hasStatus(HttpStatus.CONTENT_TOO_LARGE);
        assertThat(mvc.post().uri("/api/shop/page-error").contentType(MediaType.TEXT_PLAIN).content("TypeError"))
                .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(told("192.0.2.3", "{\"what\": \"TypeError")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(told("192.0.2.3", "null")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(told("192.0.2.3", "[\"TypeError\"]")).hasStatus(HttpStatus.BAD_REQUEST);
        watch.look();
        assertThat(watch.openCount()).isZero();
    }

    @Test
    void oneNetworkMayTellTenAMinuteAndAllNetworksSixty() {
        var limit = new PageErrors.Limit();
        for (var i = 0; i < PageErrors.FROM_ONE; i++) {
            assertThat(limit.tooMany("192.0.2.10", 7)).isFalse();
        }
        assertThat(limit.tooMany("192.0.2.10", 7)).isTrue();
        assertThat(limit.tooMany("192.0.2.11", 7)).isFalse();
        // a new minute starts from nothing
        assertThat(limit.tooMany("192.0.2.10", 8)).isFalse();
        for (var i = 1; i < PageErrors.FROM_ALL; i++) {
            assertThat(limit.tooMany("198.51.100." + i, 8)).isFalse();
        }
        assertThat(limit.tooMany("198.51.100.200", 8)).isTrue();
        assertThat(limit.tooMany("192.0.2.10", 8)).isTrue();

        // and so does the server: of 21 in a row from the server that makes the pages, which is heard each time,
        // some are turned away, even when a new minute starts among them
        var taken = 0;
        var refused = 0;
        for (var i = 0; i < 21; i++) {
            var status = told("172.18.0.12", body("RangeError: Invalid time value", "/", MAIN, true)).getResponse()
                    .getStatus();
            assertThat(status).isIn(HttpStatus.NO_CONTENT.value(), HttpStatus.TOO_MANY_REQUESTS.value());
            if (status == HttpStatus.NO_CONTENT.value()) {
                taken++;
            } else {
                refused++;
            }
        }
        assertThat(refused).isPositive();
        assertThat(taken).isBetween(PageErrors.FROM_ONE, 2 * PageErrors.FROM_ONE);
        watch.look();
        assertThat(pages()).singleElement().extracting(Problem::times).isEqualTo(taken);
        // the addresses of one home are one network, however many it has
        refused = 0;
        for (var i = 1; i <= 21; i++) {
            var status = told("2001:db8:12:34::" + i, body("RangeError: Invalid time value", "/", MAIN, false))
                    .getResponse().getStatus();
            if (status == HttpStatus.TOO_MANY_REQUESTS.value()) {
                refused++;
            }
        }
        assertThat(refused).isPositive();
    }

    @Test
    void aBrowserIsHeardOnceADayAboutAFailureAndAboutAtMostThree() {
        // a browser that says the server made the page is a browser all the same
        assertThat(told("192.0.2.30", body("TypeError: x is not a function", "/cart", MAIN, true)))
                .hasStatus(HttpStatus.NO_CONTENT);
        // so the same failure again from its network is not heard again today
        for (var name : List.of("x", "y", "z", "w")) {
            assertThat(told("192.0.2.30", body("TypeError: " + name + " is not a function", "/cart", MAIN, false)))
                    .hasStatus(HttpStatus.NO_CONTENT);
        }
        watch.look();
        assertThat(pages()).hasSize(PageErrors.KINDS_A_DAY).allSatisfy(p -> {
            assertThat(p.place()).isEqualTo("Page /cart, in a shopper's browser");
            assertThat(p.times()).isEqualTo(1);
        }).extracting(p -> p.sample().lines().findFirst().orElseThrow()).containsExactlyInAnyOrder(
                "TypeError: x is not a function", "TypeError: y is not a function", "TypeError: z is not a function");
        // the laptop that runs the shop is heard each time, as its tests tell of the same failure on every run
        for (var i = 0; i < 2; i++) {
            assertThat(told("127.0.0.1", body("TypeError: v is not a function", "/cart", MAIN, false)))
                    .hasStatus(HttpStatus.NO_CONTENT);
        }
        watch.look();
        assertThat(pages()).filteredOn(p -> p.sample().startsWith("TypeError: v")).singleElement()
                .extracting(Problem::times).isEqualTo(2);
    }

    @Test
    void aNetworkIsHeardAboutThreeFailuresADayEachOnceAndTenThousandNetworksAtMost() {
        var told = new PageErrors.Told();
        assertThat(told.first("a", "x", 7)).isTrue();
        assertThat(told.first("a", "x", 7)).isFalse();
        assertThat(told.first("b", "x", 7)).isTrue();
        assertThat(told.first("a", "y", 7)).isTrue();
        assertThat(told.first("a", "z", 7)).isTrue();
        assertThat(told.first("a", "w", 7)).isFalse();
        // a new day starts from nothing
        assertThat(told.first("a", "w", 8)).isTrue();
        for (var i = 1; i < PageErrors.NETWORKS_A_DAY; i++) {
            assertThat(told.first("n" + i, "x", 8)).isTrue();
        }
        // more networks than are held are heard the next day; those held go on
        assertThat(told.first("more", "x", 8)).isFalse();
        assertThat(told.first("a", "x", 8)).isTrue();
        assertThat(told.first("more", "x", 9)).isTrue();
    }

    @Test
    void atMostTwentyNewFailuresInPagesAreKeptInADay() {
        var now = Instant.now();
        for (var i = 0; i < 25; i++) {
            Caught.add(Noticed.page("TypeError: failure " + (char) ('a' + i), "/", MAIN, false, now));
        }
        watch.look();
        assertThat(pages()).hasSize(Watch.NEW_PAGES);
        assertThat(watch.open()).filteredOn(p -> p.what().equals("More new failures in pages than the watch keeps in a"
                + " day")).singleElement().satisfies(p -> {
                    assertThat(p.kind()).isEqualTo(Kind.CHECK);
                    assertThat(p.place()).isEqualTo("The watch of the server");
                    assertThat(p.sample()).startsWith("5 more were only counted, until ");
                });
        // one it has already is counted on as always; a new one is only counted
        var kept = pages().getFirst();
        Caught.add(Noticed.page(kept.sample().lines().findFirst().orElseThrow(), "/", MAIN, false, now));
        Caught.add(Noticed.page("TypeError: failure z", "/", MAIN, false, now));
        watch.look();
        assertThat(pages()).hasSize(Watch.NEW_PAGES).filteredOn(p -> p.id() == kept.id()).singleElement()
                .satisfies(p -> assertThat(p.times()).isEqualTo(2));
        assertThat(watch.open()).filteredOn(p -> p.kind() == Kind.CHECK).singleElement().satisfies(p -> {
            assertThat(p.times()).isEqualTo(2);
            assertThat(p.sample()).startsWith("1 more were only counted, until ");
        });
    }
}
