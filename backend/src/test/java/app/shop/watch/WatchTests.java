package app.shop.watch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import app.shop.ShopTest;
import app.shop.platform.Refused;
import app.shop.settings.Settings;
import app.shop.watch.Watch.Kind;
import app.shop.watch.Watch.Problem;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

/**
 * The watch over the server: what it notices, what it keeps of it, and when it emails the owners. The owner of these
 * tests is a new account of their own; every test is undone after it.
 */
@ShopTest
@Transactional
class WatchTests {

    private static final String OWNER = "watch-owner@example.com";
    private static final String ROUTE = "/api/shop/orders/{number}/cancel";

    @Autowired
    Watch watch;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Settings settings;

    @Autowired
    MockMvcTester mvc;

    record Sent(String subject, String body) {}

    @BeforeEach
    void start() {
        Caught.listen();
        Caught.take();
        Caught.left();
        // only what each test makes: no problems, no codes, nothing that waits to be sent, and the disk not looked at
        jdbc.sql("delete from problem").update();
        jdbc.sql("delete from phone_code").update();
        jdbc.sql("update outbox_message set failed_at = now() where sent_at is null and failed_at is null").update();
        watch.diskLookedAt(Instant.now());
        long id = jdbc.sql("insert into staff (name, email) values ('Watch owner', :email) returning id")
                .param("email", OWNER).query(Long.class).single();
        jdbc.sql("insert into staff_role (staff_id, role) values (:id, 'owner')").param("id", id).update();
    }

    @AfterEach
    void stop() {
        RequestContextHolder.resetRequestAttributes();
    }

    /** The emails about problems the owner of the tests got, the first first. */
    private List<Sent> mails() {
        return jdbc.sql("select subject, body from outbox_message where purpose = 'problem' and recipient = :email"
                        + " order by id")
                .param("email", OWNER)
                .query((rs, n) -> new Sent(rs.getString("subject"), rs.getString("body")))
                .list();
    }

    /** A failure as it comes from the code of the orders, caused by the database, with a person's data in it. */
    private static IllegalStateException failure(String message) {
        var cause = new SQLException("Key (phone)=(+919800000001) is not there");
        cause.setStackTrace(new StackTraceElement[] {new StackTraceElement("org.postgresql.Driver", "run", "Driver.java", 7)});
        var failure = new IllegalStateException(message, cause);
        failure.setStackTrace(new StackTraceElement[] {
                new StackTraceElement("org.springframework.jdbc.core.JdbcTemplate", "query", "JdbcTemplate.java", 1),
                new StackTraceElement("app.shop.orders.Orders", "cancel", "Orders.java", 120),
                new StackTraceElement("app.shop.orders.Orders$$SpringCGLIB$$0", "cancel", null, -1)});
        return failure;
    }

    /** Writes a failure in the log, as while the server answers a request to cancel an order. */
    private static void failed(String order, String phone) {
        var request = new MockHttpServletRequest("POST", "/api/shop/orders/" + order + "/cancel");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, ROUTE);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            LoggerFactory.getLogger("app.shop.orders.Orders").error("Order " + order + " of " + phone
                    + " could not be cancelled", failure("Stock 'Chai mug' went below 0"));
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    private Problem only() {
        var open = watch.open();
        assertThat(open).hasSize(1);
        return open.getFirst();
    }

    @Test
    void whatCouldBeAPersonsIsBlankedOut() {
        assertThat(Noticed.blank("No order AZ-2026-00042 for +919800000001, ravi@example.com, 'Ravi Kumar' at"
                + " 10.0.0.12 (https://amazoo.example/orders/42?x=1)"))
                .isEqualTo("No order AZ-…-… for +…, …@…, '…' at … (…)");
        assertThat(Noticed.blank("duplicate key value violates unique constraint \"customer_phone_key\" Detail: Key"
                + " (phone)=(+919800000001) already exists."))
                .isEqualTo("duplicate key value violates unique constraint \"…\" Detail: Key (phone)=(…) already exists.");
        assertThat(Noticed.blank("No cart 3f2b6c1e-9a7d-4e2b-8c1f-0a1b2c3d4e5f from fe80::1ff:fe23:4567:890a"))
                .isEqualTo("No cart … from …");
        // what PostgreSQL says of a row, and where in the database, but for the key that a row had twice (above)
        assertThat(Noticed.blank("ERROR: null value in column \"city\" of relation \"address\" violates not-null"
                + " constraint\n  Detail: Failing row contains (7, Ravi Kumar, MG Road, null).\n  Where: SQL function"
                + " tidy, Ravi Kumar"))
                .isEqualTo("ERROR: null value in column \"…\" of relation \"…\" violates not-null constraint\n"
                        + "  Detail: …\n  Where: …");
        assertThat(Noticed.blank("new row violates check constraint \"x\": Failing row contains (Ravi Kumar)."))
                .isEqualTo("new row violates check constraint \"…\": Failing row contains …");
        // of a long message only the start is looked at, and a quote it cuts through is blanked out all the same
        assertThat(Noticed.blank("\"" + "x".repeat(1980) + "\" 'Ravi Kumar of MG Road, Bengaluru'"))
                .isEqualTo("\"…\" '…'…");
        assertThat(Noticed.blank("ravi ".repeat(200_000))).hasSize(300).endsWith("…");
        // what is no person's stays: names in the code, small numbers, and two colons with nothing around them
        assertThat(Noticed.blank("Watch::look failed 3 times in Orders.java:120")).isEqualTo("Watch::look failed 3 times"
                + " in Orders.java:120");
        assertThat(Noticed.blank("a".repeat(400))).hasSize(300).endsWith("…");
        assertThat(Noticed.blank(null)).isEmpty();
    }

    @Test
    void aFailureInTheLogIsKeptWithoutAPersonsDataAndTheOwnersHearOfItOnce() {
        failed("AZ-2026-00042", "+919800000001");
        failed("AZ-2026-00043", "+919800000002");
        watch.look();

        // the same failure twice is one problem, told where it happened as the code names it, without the order
        var problem = only();
        assertThat(problem.kind()).isEqualTo(Kind.FAILURE);
        assertThat(problem.what()).isEqualTo("IllegalStateException, because of SQLException");
        assertThat(problem.place()).isEqualTo("POST " + ROUTE);
        assertThat(problem.times()).isEqualTo(2);
        assertThat(problem.sample()).isEqualTo("""
                Order AZ-…-… of +… could not be cancelled
                IllegalStateException: Stock '…' went below 0
                    at app.shop.orders.Orders.cancel:120
                Because of: SQLException: Key (phone)=(…) is not there
                    at org.postgresql.Driver.run:7""");
        assertThat(problem.toldAt()).isNotNull();
        assertThat(problem.doneAt()).isNull();

        var mail = mails();
        assertThat(mail).hasSize(1);
        assertThat(mail.getFirst().subject()).isEqualTo(settings.shopName() + ": a problem on the server");
        assertThat(mail.getFirst().body())
                .startsWith("Hello,\n\nSomething is wrong on the server of " + settings.shopName() + ":\n\n"
                        + "1. IllegalStateException, because of SQLException\n   Where: POST " + ROUTE
                        + "\n   Happened 2 times, the last time at ")
                .contains("mark it so on the Problems page of the admin", "\nDetails\n\n1. Order AZ-…-… of +…")
                .endsWith("Nothing in this email is about a shopper. It goes to the owners of the shop only.\n")
                .doesNotContain("9800000001", "00042", "Chai");

        // it happens again: no new email until 6 hours after the last one
        failed("AZ-2026-00044", "+919800000003");
        watch.look();
        assertThat(only().times()).isEqualTo(3);
        assertThat(mails()).hasSize(1);
        jdbc.sql("update problem set told_at = told_at - interval '5 hours 50 minutes'").update();
        watch.look();
        assertThat(mails()).hasSize(1);
        jdbc.sql("update problem set told_at = told_at - interval '10 minutes'").update();
        watch.look();
        assertThat(mails()).hasSize(2);
        assertThat(mails().getLast().body()).contains("Happened 3 times, the last time at ");

        // and when it does not happen again, there is nothing to tell
        jdbc.sql("update problem set told_at = told_at - interval '7 hours'").update();
        watch.look();
        assertThat(mails()).hasSize(2);
    }

    @Test
    void aBrowserThatWentAwayAndTheWatchItselfAreNoProblem() {
        var orders = LoggerFactory.getLogger("app.shop.orders.Orders");
        orders.error("Could not answer", new IOException("Connection reset by peer"));
        orders.warn("Only a warning", failure("Not this"));
        LoggerFactory.getLogger("app.shop.watch.Watch").error("The watch itself", failure("Nor this"));
        watch.look();
        assertThat(watch.open()).isEmpty();
        assertThat(mails()).isEmpty();
    }

    @Test
    void aFailureOutsideARequestIsToldWhereInTheCode() {
        LoggerFactory.getLogger("app.shop.orders.Lapses").error("The job of the lapsed orders failed",
                failure("Not now"));
        LoggerFactory.getLogger("app.shop.orders.Lapses").error("Order AZ-2026-00045 lapsed twice");
        watch.look();
        assertThat(watch.open()).extracting(Problem::what, Problem::place).containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple("IllegalStateException, because of SQLException", "Orders.cancel"),
                org.assertj.core.groups.Tuple.tuple("Order AZ-…-… lapsed twice", "Lapses"));
        // both in one email, the last first
        assertThat(mails()).singleElement().satisfies(m -> {
            assertThat(m.subject()).isEqualTo(settings.shopName() + ": 2 problems on the server");
            assertThat(m.body()).contains("2 things are wrong on the server of ", "1. ", "2. ", "Happened once, at ");
        });
    }

    @Test
    void aSlowAnswerIsToldWhenItHappenedFiveTimes() throws Exception {
        var timing = new Timing(Duration.ofMillis(1));
        for (var i = 1; i <= 5; i++) {
            var request = new MockHttpServletRequest("GET", "/api/shop/search");
            timing.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
                req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/shop/search");
                pause();
            });
            // photos and films take as long as the line of the shopper is slow
            timing.doFilter(new MockHttpServletRequest("GET", "/media/chai-mug.jpg"), new MockHttpServletResponse(),
                    (req, res) -> pause());
            // and so does a form, which the server reads while it answers
            var form = new MockHttpServletRequest("POST", "/api/shop/missed");
            form.setContentType("application/x-www-form-urlencoded");
            timing.doFilter(form, new MockHttpServletResponse(), (req, res) -> {
                req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/shop/missed");
                pause();
            });
            watch.look();
            var slow = only();
            assertThat(slow.kind()).isEqualTo(Kind.SLOW);
            assertThat(slow.what()).isEqualTo("Took more than 0 seconds");
            assertThat(slow.place()).isEqualTo("GET /api/shop/search");
            assertThat(slow.times()).isEqualTo(i);
            assertThat(mails()).hasSize(i < 5 ? 0 : 1);
        }
    }

    private static void pause() {
        try {
            Thread.sleep(3);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void aProblemDealtWithOpensAgainWhenItComesBack() {
        failed("AZ-2026-00046", "+919800000004");
        watch.look();
        var problem = only();
        var done = watch.markDone(problem.id()).orElseThrow();
        assertThat(done.doneAt()).isNotNull();
        assertThat(watch.markDone(problem.id())).isEmpty();
        assertThat(watch.problem(problem.id()).doneAt()).isEqualTo(done.doneAt());
        assertThat(watch.open()).isEmpty();
        assertThat(watch.openCount()).isZero();
        assertThat(watch.done()).extracting(Problem::id).containsExactly(problem.id());

        // what was noticed before it was dealt with does not open it again
        watch.keep(List.of(Noticed.failure("Order AZ-2026-00047 of +919800000005 could not be cancelled",
                failure("Stock 'Kurta' went below 0"), "app.shop.orders.Orders", "POST " + ROUTE,
                done.doneAt().minusSeconds(1))));
        assertThat(watch.open()).isEmpty();

        // when it happens after, it is open again, counted from 1, and the owners hear of it again at once
        failed("AZ-2026-00048", "+919800000006");
        watch.look();
        var again = only();
        assertThat(again.id()).isEqualTo(problem.id());
        assertThat(again.times()).isEqualTo(1);
        assertThat(again.doneAt()).isNull();
        assertThat(again.firstAt()).isAfter(done.doneAt());
        assertThat(mails()).hasSize(2);
        assertThat(mails().getLast().body()).contains("Happened once, at ");
    }

    @Test
    void aProblemIsForgottenNinetyDaysAfterItLastHappened() {
        failed("AZ-2026-00049", "+919800000007");
        watch.look();
        jdbc.sql("update problem set first_at = first_at - interval '89 days', last_at = last_at - interval '89 days'")
                .update();
        watch.look();
        assertThat(watch.open()).hasSize(1);
        jdbc.sql("update problem set first_at = first_at - interval '2 days', last_at = last_at - interval '2 days'")
                .update();
        watch.look();
        assertThat(watch.open()).isEmpty();
    }

    @Test
    void textsThatWaitTooLongAreAProblem() {
        jdbc.sql("""
                insert into outbox_message (channel, recipient, phone, purpose, body, created_at, next_try, tries, trouble)
                values ('sms', '+919800000008', '+919800000008', 'order', 'Amazoo: order AZ-2026-00050 is placed.',
                        now() - interval '11 minutes', now() + interval '1 hour', 3, 'No SMS service is set up.')
                """).update();
        watch.look();
        var waiting = only();
        assertThat(waiting.kind()).isEqualTo(Kind.CHECK);
        assertThat(waiting.what()).isEqualTo("Texts wait more than 10 minutes to be sent");
        assertThat(waiting.place()).isEqualTo("Sending texts and emails");
        assertThat(waiting.sample()).startsWith("The oldest has waited since ").doesNotContain("9800000008");
        assertThat(mails()).singleElement().satisfies(m -> assertThat(m.body()).contains("Noticed at "));
    }

    @Test
    void manyCodesInAnHourAreAProblem() {
        jdbc.sql("""
                insert into phone_code (phone, hash, asker, until)
                select '+910000000000', 'flood', 'flood', now() + interval '10 minutes' from generate_series(1, 399)
                """).update();
        watch.look();
        assertThat(watch.open()).isEmpty();

        jdbc.sql("insert into phone_code (phone, hash, asker, until) values ('+910000000001', 'flood', 'flood', now())")
                .update();
        watch.look();
        var busy = only();
        assertThat(busy.kind()).isEqualTo(Kind.CHECK);
        assertThat(busy.what()).isEqualTo("Many codes were asked for in the last hour");
        assertThat(busy.place()).isEqualTo("Codes by text and email");
        assertThat(busy.sample()).startsWith("400 codes went out in the hour before ").contains("tell whoever looks"
                + " after the server.").doesNotContain("9100000000");
        assertThat(mails()).singleElement().satisfies(m -> assertThat(m.body()).contains("Many codes were asked for"));
    }

    @Test
    void aDiskIsAlmostFullWithLessThanFiveGigabytesOrATenthFree() {
        var gb = 1024L * 1024 * 1024;
        var now = Instant.now();
        assertThat(Watch.full(50 * gb, 100 * gb, now)).isEmpty();
        assertThat(Watch.full(6 * gb, 50 * gb, now)).isEmpty();
        assertThat(Watch.full(4 * gb, 30 * gb, now)).hasValueSatisfying(n -> {
            assertThat(n.what()).isEqualTo("The disk is almost full");
            assertThat(n.sample()).startsWith("4.0 GB of 30.0 GB are free.");
        });
        assertThat(Watch.full(9 * gb, 100 * gb, now)).isPresent();
        assertThat(Watch.full(0, 0, now)).isEmpty();
    }

    @Test
    void anOwnerMayAskForATestOnceAMinuteAndItHoldsNothingBack() {
        var test = watch.test();
        assertThat(test.kind()).isEqualTo(Kind.TEST);
        assertThat(test.toldAt()).isNotNull();
        assertThat(mails()).singleElement().satisfies(m -> {
            assertThat(m.subject()).isEqualTo(settings.shopName() + ": a test of the emails about problems");
            assertThat(m.body()).startsWith("Hello,\n\nThis is the test an owner asked for on the Problems page of the"
                    + " admin of " + settings.shopName() + ", at ").contains("Nothing is wrong.");
        });
        assertThatThrownBy(watch::test).isInstanceOfSatisfying(Refused.class, e -> {
            assertThat(e.field()).isEqualTo("test");
            assertThat(e.getMessage()).startsWith("A test email went less than a minute ago.");
        });

        // a real problem right after still goes at once, and without the test in it
        failed("AZ-2026-00051", "+919800000009");
        watch.look();
        assertThat(mails()).hasSize(2);
        assertThat(mails().getLast().subject()).isEqualTo(settings.shopName() + ": a problem on the server");

        jdbc.sql("update problem set last_at = last_at - interval '2 minutes' where kind = 'test'").update();
        assertThat(watch.test().times()).isEqualTo(2);
        assertThat(mails()).hasSize(3);
    }

    @Test
    void tooManyAtOnceAreCounted() {
        // noticed in the seconds before the watch looks, as on the server: what it says of the rest is newer, and
        // shown first
        var before = Instant.now().minusSeconds(5);
        for (var i = 0; i < 510; i++) {
            Caught.add(Noticed.check("Something " + i, "Somewhere", "", before));
        }
        watch.look();
        assertThat(watch.openCount()).isEqualTo(501);
        assertThat(watch.open()).filteredOn(p -> p.what().startsWith("More problems at once")).singleElement()
                .satisfies(p -> assertThat(p.sample()).startsWith("10 more were only counted"));
    }

    @Test
    void aMonitorOutsideSeesWhetherTheServerAnswers() {
        assertThat(mvc.get().uri("/actuator/health")).hasStatus(HttpStatus.OK).bodyJson()
                .extractingPath("$.status").isEqualTo("UP");
    }
}
