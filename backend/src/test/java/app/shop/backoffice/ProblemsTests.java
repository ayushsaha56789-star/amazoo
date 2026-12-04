package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import app.shop.ShopTest;
import app.shop.settings.Settings;
import app.shop.staff.ActivityLog;
import app.shop.staff.Role;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The Problems page of the admin: what went wrong on the server, for the owners only. An owner marks a problem dealt
 * with, or asks for a test email; both are written to the log. Every test is undone after it.
 */
@ShopTest
@Transactional
class ProblemsTests {

    private static final String PATH = "/problems";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Settings settings;

    @Autowired
    ActivityLog log;

    Admin owner;

    @BeforeEach
    void start() {
        jdbc.sql("delete from problem").update();
        owner = Admin.owner(mvc, json, jdbc);
    }

    /** A problem as the watch keeps it, that last happened this many minutes ago, and was dealt with then, if given. */
    private long problem(String kind, String what, String place, int times, int minutesAgo,
            @Nullable Integer doneMinutesAgo) {
        var now = OffsetDateTime.now(ZoneOffset.UTC);
        return jdbc.sql("""
                insert into problem (kind, key, what, place, sample, times, first_at, last_at, done_at)
                values (:kind, :key, :what, :place, :sample, :times, :first, :last, :done)
                returning id
                """)
                .param("kind", kind).param("key", kind + "|" + what + "|" + place).param("what", what)
                .param("place", place).param("sample", what + "\n    at app.shop.orders.Orders.place:42")
                .param("times", times).param("first", now.minusMinutes(minutesAgo + 60L))
                .param("last", now.minusMinutes(minutesAgo))
                .param("done", doneMinutesAgo == null ? null : now.minusMinutes(doneMinutesAgo))
                .query(Long.class)
                .single();
    }

    private String email(Admin staff) {
        return jdbc.sql("select email from staff where id = :id").param("id", staff.account()).query(String.class)
                .single();
    }

    private static List<String> whats(JsonNode problems) {
        return Admin.each(problems).map(p -> p.get("what").asString()).toList();
    }

    @Test
    void theOwnersSeeWhatWentWrongNewestFirstAndMarkItDealtWithOnce() {
        var failure = problem("failure", "IllegalStateException, because of SQLException", "POST /api/shop/orders", 2,
                30, null);
        problem("slow", "Took more than 3 seconds", "GET /api/shop/search", 7, 5, null);
        problem("check", "The disk is almost full", "The disk of the server", 1, 60 * 24 * 40, 60 * 24 * 31);

        var page = owner.get(PATH);
        assertThat(whats(page.get("open"))).containsExactly("Took more than 3 seconds",
                "IllegalStateException, because of SQLException");
        var slow = page.get("open").get(0);
        assertThat(slow.get("kind").asString()).isEqualTo("SLOW");
        assertThat(slow.get("place").asString()).isEqualTo("GET /api/shop/search");
        assertThat(slow.get("times").asInt()).isEqualTo(7);
        assertThat(slow.has("firstAt")).isTrue();
        assertThat(slow.has("lastAt")).isTrue();
        assertThat(slow.has("toldAt")).isFalse();
        assertThat(slow.has("doneAt")).isFalse();
        // dealt with more than 30 days ago: no longer shown
        assertThat(page.get("done")).isEmpty();
        assertThat(Admin.strings(page.get("owners"))).contains(email(owner));
        // the tests show their emails in the test inbox, and have no email service to send through
        assertThat(page.get("testInbox").asBoolean()).isTrue();
        assertThat(page.get("email").asBoolean()).isFalse();
        assertThat(page.get("mails")).isEmpty();
        assertThat(owner.get(PATH + "/open").get("open").asInt()).isEqualTo(2);

        var done = owner.post(PATH + "/" + failure + "/done", Map.of());
        assertThat(done.get("id").asLong()).isEqualTo(failure);
        assertThat(done.has("doneAt")).isTrue();
        var entries = log.read(null, "problem", failure, null);
        assertThat(entries).singleElement().satisfies(e -> {
            assertThat(e.staffId()).isEqualTo(owner.account());
            assertThat(e.sentence()).isEqualTo(
                    "Marked as dealt with: IllegalStateException, because of SQLException (POST /api/shop/orders).");
        });

        // a second time, as from a second tab, changes nothing and writes nothing
        var again = owner.post(PATH + "/" + failure + "/done", Map.of());
        assertThat(again.get("doneAt").asString()).isEqualTo(done.get("doneAt").asString());
        assertThat(log.read(null, "problem", failure, null)).hasSize(1);

        var after = owner.get(PATH);
        assertThat(whats(after.get("open"))).containsExactly("Took more than 3 seconds");
        assertThat(whats(after.get("done"))).containsExactly("IllegalStateException, because of SQLException");
        assertThat(owner.get(PATH + "/open").get("open").asInt()).isEqualTo(1);
    }

    @Test
    void anOwnerAsksForATestEmailOnceAMinuteAndEveryActiveOwnerGetsIt() {
        var second = owner.with(Role.OWNER);
        var former = owner.with(Role.OWNER);
        jdbc.sql("update staff set active = false where id = :id").param("id", former.account()).update();
        var packer = owner.with(Role.PACKING);

        var test = owner.post(PATH + "/test", Map.of());
        assertThat(test.get("kind").asString()).isEqualTo("TEST");
        assertThat(test.get("what").asString()).isEqualTo("A test of the emails about problems");
        assertThat(test.get("place").asString()).isEqualTo("The Problems page of the admin");
        assertThat(test.get("times").asInt()).isEqualTo(1);
        assertThat(test.has("toldAt")).isTrue();
        var id = test.get("id").asLong();
        assertThat(log.read(null, "problem", id, null)).singleElement()
                .satisfies(e -> assertThat(e.sentence()).isEqualTo("Sent a test email about problems to the owners."));

        var sent = jdbc.sql("select recipient from outbox_message where purpose = 'problem' and subject = :subject")
                .param("subject", settings.shopName() + ": a test of the emails about problems")
                .query(String.class)
                .list();
        assertThat(sent).contains(email(owner), email(second)).doesNotContain(email(former), email(packer));

        // the test shows on the page too, and may be marked dealt with as a problem; each owner sees their own email
        // in the test inbox of the page
        var page = owner.get(PATH);
        assertThat(whats(page.get("open"))).containsExactly("A test of the emails about problems");
        assertThat(page.get("mails")).singleElement().satisfies(mail -> {
            assertThat(mail.get("subject").asString())
                    .isEqualTo(settings.shopName() + ": a test of the emails about problems");
            assertThat(mail.get("body").asString()).contains("Nothing is wrong.");
            assertThat(mail.has("at")).isTrue();
        });
        assertThat(second.get(PATH).get("mails")).hasSize(1);

        assertThat(owner.refused(POST, PATH + "/test", null, "test"))
                .isEqualTo("A test email went less than a minute ago. Please look in your mailbox, and try again in a"
                        + " moment.");
        assertThat(second.refused(POST, PATH + "/test", null, "test")).startsWith("A test email went less than");
        assertThat(log.read(null, "problem", id, null)).hasSize(1);
    }

    @Test
    void aProblemThatIsNoLongerHereIsNotFound() {
        assertThat(owner.send(POST, PATH + "/999999999/done", null)).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void onlyTheOwnersComeHere() {
        var id = problem("failure", "NullPointerException", "Lapses", 1, 1, null);
        for (var other : new Admin[] {owner.with(Role.PACKING), owner.with(Role.PRODUCTS), owner.with(Role.ANSWERS),
                owner.with()}) {
            assertThat(other.send(GET, PATH, null)).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(other.send(GET, PATH + "/open", null)).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(other.send(POST, PATH + "/test", null)).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(other.send(POST, PATH + "/" + id + "/done", null)).hasStatus(HttpStatus.FORBIDDEN);
        }
        assertThat(owner.nobody().send(GET, PATH, null)).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(owner.nobody().send(POST, PATH + "/test", null)).hasStatus(HttpStatus.UNAUTHORIZED);
        // another website's page may not ask for it in an owner's name
        assertThat(owner.sendWithoutToken(POST, PATH + "/test", null)).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(owner.get(PATH + "/open").get("open").asInt()).isEqualTo(1);
    }
}
