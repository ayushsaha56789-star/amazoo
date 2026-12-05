package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import app.shop.ShopTest;
import app.shop.staff.Role;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The money paid online, on the admin website, for who looks after the money and nobody else: a day is matched with
 * the gateway when asked, and a difference is closed with the reason, which goes to the log. How the match and the
 * refunds work is in the payments' own tests.
 */
@ShopTest
class PaymentsDeskTests {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE d MMMM uuuu", Locale.ENGLISH);

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Test
    void onlyWhoLooksAfterTheMoneySeesThePaymentsPage() {
        var owner = Admin.owner(mvc, json, jdbc);
        var money = owner.with(Role.MONEY);
        var page = money.get("/payments");
        assertThat(page.get("on").asBoolean()).isTrue();
        assertThat(page.get("gateway").asString()).isEqualTo("The pretend gateway: no money moves");
        assertThat(owner.send(HttpMethod.GET, "/payments", null)).hasStatusOk();

        // who packs, who looks after products, and who may only look see none of it
        for (var other : List.of(owner.with(Role.PACKING), owner.with(Role.PRODUCTS), owner.with())) {
            assertThat(other.send(HttpMethod.GET, "/payments", null)).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(other.send(HttpMethod.POST, "/payments/days/2026-01-01", null)).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(other.send(HttpMethod.POST, "/payments/differences/1/close", Map.of("reason", "Seen.")))
                    .hasStatus(HttpStatus.FORBIDDEN);
            assertThat(other.send(HttpMethod.POST, "/payments/refunds/1/again", null)).hasStatus(HttpStatus.FORBIDDEN);
        }
        assertThat(owner.nobody().send(HttpMethod.GET, "/payments", null)).hasStatus(HttpStatus.UNAUTHORIZED);
        // nor a page of another website, in the name of who looks after the money
        assertThat(money.sendWithoutToken(HttpMethod.POST, "/payments/refunds/1/again", null))
                .hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void aDayIsMatchedWhenAskedAndADifferenceIsClosedWithTheReason() {
        var money = Admin.owner(mvc, json, jdbc).with(Role.MONEY);
        var today = LocalDate.now(INDIA);
        var yesterday = today.minusDays(1);

        // a day that is over, and of the last year
        assertThat(money.refused(HttpMethod.POST, "/payments/days/" + today, null, "day"))
                .isEqualTo("A day can be matched once it is over.");
        assertThat(money.refused(HttpMethod.POST, "/payments/days/yesterday", null, "day"))
                .isEqualTo("Please choose a day.");
        assertThat(money.refused(HttpMethod.POST, "/payments/days/" + today.minusYears(1).minusDays(2), null, "day"))
                .isEqualTo("Days of more than a year ago are not matched again.");
        var matched = money.post("/payments/days/" + yesterday, Map.of());
        assertThat(matched.get("said").asString()).startsWith("Matched " + DAY.format(yesterday) + ": ");
        var row = Admin.each(matched.get("page").get("days"))
                .filter(day -> day.get("day").asString().equals(yesterday.toString())).findFirst().orElseThrow();
        assertThat(row.get("shown").asString()).isEqualTo(DAY.format(yesterday));

        // a payment the gateway took, and the shop never had
        var what = "pay_EXAMPLE" + ThreadLocalRandom.current().nextLong(1_000_000_000L, 10_000_000_000L);
        var day = today.minusDays(300);
        long id = jdbc.sql("""
                insert into pay_difference (day, gateway, what, kind, theirs)
                values (:day, 'pretend', :what, 'not_here', 123.00)
                returning id
                """).param("day", day).param("what", what).query(Long.class).single();
        var open = difference(money.get("/payments"), id);
        assertThat(open.get("what").asString()).isEqualTo(what);
        assertThat(open.get("day").asString()).isEqualTo(day.toString());
        assertThat(open.get("shown").asString()).isEqualTo(DAY.format(day));
        assertThat(open.get("refund").asBoolean()).isFalse();
        assertThat(open.get("kind").asString()).isEqualTo("NOT_HERE");
        assertThat(open.get("said").asString()).isEqualTo("The gateway took ₹123, and the shop has no such payment.");
        assertThat(open.get("theirs").asString()).isEqualTo("₹123");
        assertThat(open.path("number").isMissingNode()).isTrue();
        assertThat(open.path("shop").isMissingNode()).isTrue();

        // closed with the reason, which is kept, and written in the log in the name of who closed it
        var close = "/payments/differences/" + id + "/close";
        assertThat(money.refused(HttpMethod.POST, close, Map.of("reason", "  "), "reason"))
                .isEqualTo("Please write why.");
        assertThat(money.refused(HttpMethod.POST, close, Map.of("reason", "x".repeat(301)), "reason"))
                .isEqualTo("Please keep this under 300 letters.");
        var reason = "Paid on a link made by hand on the gateway's website.";
        var closed = money.post(close, Map.of("reason", reason));
        assertThat(closed.get("said").asString()).isEqualTo("Closed: the difference of payment " + what + ".");
        assertThat(Admin.each(closed.get("page").get("differences")).noneMatch(d -> d.get("id").asLong() == id))
                .isTrue();
        assertThat(jdbc.sql("select closed_by || ' ' || reason from pay_difference where id = :id").param("id", id)
                .query(String.class).single()).isEqualTo(money.account() + " " + reason);
        assertThat(jdbc.sql("""
                select staff_id || ' ' || sentence from audit_log where subject = 'payment' and subject_id = :id
                """).param("id", id).query(String.class).list())
                .containsExactly(money.account() + " Closed the difference of payment " + what + " in the match of "
                        + DAY.format(day) + ": " + reason);

        // closed once, and only one that is there
        assertThat(money.refused(HttpMethod.POST, close, Map.of("reason", "Again."), "reason"))
                .isEqualTo("This difference is closed already.");
        assertThat(money.send(HttpMethod.POST, "/payments/differences/" + Long.MAX_VALUE + "/close",
                Map.of("reason", "Nothing."))).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(money.send(HttpMethod.POST, "/payments/refunds/" + Long.MAX_VALUE + "/again", null))
                .hasStatus(HttpStatus.NOT_FOUND);
    }

    /** A difference on the page, by its id. */
    private static JsonNode difference(JsonNode page, long id) {
        return Admin.each(page.get("differences")).filter(d -> d.get("id").asLong() == id).findFirst().orElseThrow();
    }
}
