package app.shop;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;

import app.shop.orders.Orders;
import app.shop.orders.Returns;
import app.shop.staff.SignedIn;
import app.shop.stock.Stock;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the shop keeps about a shopper, which they can download, and deleting their account (phase 5B-2). An account
 * goes once nothing of it is under way, after the code that signs in; its orders stay for the law, set apart, and the
 * shop never shows them to a shopper again, not even to somebody who gets the same number later.
 */
@ShopTest
class AccountTests {

    private static final String MUG = "chai-mug-320-ml";
    private static final Pattern ORDER_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your order\\."
            + " It works for 10 minutes\\. Nobody from .+ will ever ask you for it\\.");
    private static final Pattern SIGN_IN_CODE = Pattern.compile("(\\d{6}) is your .+ sign-in code\\."
            + " It works for 10 minutes\\. Nobody from .+ will ever ask you for it\\.");
    private static final Map<String, String> ADDRESS = Map.of("name", "Asha Rao", "house", "Flat 12, Lake View",
            "area", "", "city", "Bengaluru", "state", "Karnataka", "pin", "560001");
    private static final String DATA = "/api/shop/account/data";
    private static final String DELETE = "/api/shop/account/delete";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Stock stock;

    @Autowired
    Orders orders;

    @Test
    void aShopperDownloadsWhatTheShopKeepsAboutThem() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var browser = new Browser();
            // a guest has no account to download, nor to delete
            refused(browser.send(mvc.get().uri(DATA)), "phone");
            refused(browser.send(mvc.get().uri(DELETE)), "phone");

            browser.signIn(phone);
            var number = browser.buy(mug, 1, phone);
            browser.put(mug, 2);
            browser.wish();

            var answer = browser.send(mvc.get().uri(DATA));
            assertThat(answer).hasStatusOk();
            var response = answer.getResponse();
            assertThat(response.getHeader(HttpHeaders.CONTENT_DISPOSITION))
                    .matches("attachment; filename=\"[a-z0-9-]+-your-data-\\d{4}-\\d{2}-\\d{2}\\.json\"");
            assertThat(response.getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
            assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_JSON_VALUE);
            var file = new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
            // laid out for a person to read too
            assertThat(file.lines().count()).isGreaterThan(20);

            var data = json.readTree(file);
            assertThat(data.get("account").get("phone").asString()).isEqualTo(stored(phone));
            assertThat(data.get("account").get("agreed")).isNotNull();
            assertThat(data.get("signedIn")).hasSize(1);
            assertThat(numbers(data.get("orders"))).containsExactly(number);
            assertThat(data.get("orders").get(0)).isEqualTo(read(browser.page(number)));
            assertThat(data.get("cart").get("count").asInt()).isEqualTo(2);
            assertThat(data.get("wishlist").get("count").asInt()).isOne();
            assertThat(data.get("wishlistSharing").get("shared").asBoolean()).isFalse();
            assertThat(data.get("complaints")).isEmpty();
            assertThat(data.get("alerts")).isEmpty();
            assertThat(data.get("priceAlerts")).isEmpty();
            assertThat(data.get("reviews")).isEmpty();
            assertThat(data.get("alsoKept")).hasSize(3);
            // the texts are there, but never a code in them: the codes work for a while still
            var bodies = data.get("messages").valueStream().map(m -> m.get("body").asString()).toList();
            assertThat(bodies).isNotEmpty();
            assertThat(data.get("messages").get(0).get("channel").asString()).isEqualTo("text");
            for (var code : browser.codes) {
                assertThat(bodies).noneMatch(body -> body.contains(code));
            }
            // never the number by which the shop knows the browsers of the account
            assertThat(file).doesNotContain(owner(phone).toString());
        });
    }

    @Test
    void anAccountWithSomethingUnderWayIsNotDeletedYet() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var browser = new Browser();
            browser.signIn(phone);
            var number = browser.buy(mug, 1, phone);

            // an order on its way
            assertThat(read(browser.send(mvc.get().uri(DELETE))).get("notYet").asString())
                    .isEqualTo(Orders.STILL_COMING);
            assertThat(refused(browser.post(DELETE + "/code", Map.of()), "account")).isEqualTo(Orders.STILL_COMING);
            assertThat(refused(browser.post(DELETE, Map.of("code", "123456")), "account"))
                    .isEqualTo(Orders.STILL_COMING);
            read(browser.post("/api/shop/orders/" + number + "/cancel", Map.of()));

            // a return that is not over
            long order = jdbc.sql("select id from orders where number = :n").param("n", digits(number))
                    .query(Long.class).single();
            long giveBack = jdbc.sql("""
                    insert into return_request (order_id, amount, refund_to, upi, sent_to)
                    values (:order, 149, 'upi', 'asha@okaxis', 'UPI ID as***@okaxis') returning id
                    """).param("order", order).query(Long.class).single();
            assertThat(read(browser.send(mvc.get().uri(DELETE))).get("notYet").asString())
                    .isEqualTo(Returns.STILL_OPEN);
            assertThat(refused(browser.post(DELETE + "/code", Map.of()), "account")).isEqualTo(Returns.STILL_OPEN);
            jdbc.sql("update return_request set status = 'withdrawn', upi = null, closed_at = now() where id = :id")
                    .param("id", giveBack).update();

            // a complaint that is open
            read(browser.post("/api/shop/complaints", Map.of("about", "OTHER", "words", "Where is my refund?")));
            assertThat(read(browser.send(mvc.get().uri(DELETE))).get("notYet").asString()).contains("complaint");
            long staff = SignedIn.account(SignedIn.as(jdbc));
            jdbc.sql("""
                    update complaint set answered_at = now(), closed_at = now(), closed_by = :staff
                    where customer_id = (select id from customer where phone = :p)
                    """).param("staff", staff).param("p", stored(phone)).update();

            // all over now
            var deleting = read(browser.send(mvc.get().uri(DELETE)));
            assertThat(deleting.hasNonNull("notYet")).isFalse();
            assertThat(deleting.get("stays")).hasSize(4);
            assertThat(read(browser.post(DELETE + "/code", Map.of())).get("again").asInt()).isPositive();
        });
    }

    @Test
    void aDeletedAccountKeepsOnlyItsOrdersForTheLawAndNobodySeesThemAgain() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var browser = new Browser();
            browser.signIn(phone);
            var number = browser.buy(mug, 1, phone);
            read(browser.post("/api/shop/orders/" + number + "/cancel", Map.of()));
            browser.put(mug, 1);
            browser.wish();
            var owner = owner(phone);
            long customer = jdbc.sql("select id from customer where phone = :p").param("p", stored(phone))
                    .query(Long.class).single();
            var laptop = new Browser();
            laptop.signIn(phone);

            // the code is the one that signs in, and a wrong one deletes nothing
            read(browser.post(DELETE + "/code", Map.of()));
            var code = newest(SIGN_IN_CODE, phone);
            refused(browser.post(DELETE, Map.of("code", wrong(code))), "code");
            assertThat(count("select count(*) from customer where id = :x", customer)).isOne();

            var gone = read(browser.post(DELETE, Map.of("code", code)));
            assertThat(gone.get("kept").asInt()).isOne();

            // this browser and every other one of the account are signed out, with nothing
            assertThat(read(browser.send(mvc.get().uri("/api/shop/me"))).hasNonNull("phone")).isFalse();
            assertThat(read(laptop.send(mvc.get().uri("/api/shop/me"))).hasNonNull("phone")).isFalse();
            assertThat(read(browser.send(mvc.get().uri("/api/shop/cart"))).get("count").asInt()).isZero();
            // what was kept for the account alone is gone
            assertThat(count("select count(*) from customer where id = :x", customer)).isZero();
            assertThat(count("select count(*) from customer_session where customer_id = :x", customer)).isZero();
            assertThat(count("select count(*) from consent where customer_id = :x", customer)).isZero();
            assertThat(count("select count(*) from complaint where customer_id = :x", customer)).isZero();
            assertThat(jdbc.sql("select count(*) from cart where owner = :o").param("o", owner).query(Long.class)
                    .single()).isZero();
            assertThat(jdbc.sql("select count(*) from wishlist where owner = :o").param("o", owner).query(Long.class)
                    .single()).isZero();
            assertThat(jdbc.sql("select count(*) from outbox_message where recipient = :p").param("p", stored(phone))
                    .query(Long.class).single()).isZero();
            assertThat(count("select count(*) from erased_account where customer_id = :x", customer)).isOne();
            // the order stays for the law, set apart, and the log of the shop says why
            var kept = jdbc.sql("select id, customer_id, hidden_at from orders where number = :n")
                    .param("n", digits(number)).query((rs, n) -> {
                        assertThat(rs.getObject("customer_id")).isNull();
                        assertThat(rs.getTimestamp("hidden_at")).isNotNull();
                        return rs.getLong("id");
                    }).single();
            assertThat(jdbc.sql("select sentence from audit_log where subject = 'order' and subject_id = :id")
                    .param("id", kept).query(String.class).list())
                    .anyMatch(s -> s.startsWith("Its shopper deleted their account"));
            // a code of the old account signs nobody in, and deletes nothing more
            refused(browser.post(DELETE, Map.of("code", code)), "phone");

            // the same number later: a guest order, and then a new account, which has only what is its own
            var later = new Browser().buy(mug, 1, phone);
            browser.signIn(phone);
            assertThat(numbers(browser.orders())).containsExactly(later);
            assertThat(browser.page(number)).hasStatus(HttpStatus.NOT_FOUND);
            assertThat(read(browser.send(mvc.get().uri(DATA))).get("orders")).hasSize(1);
            // a new account with a number of its own in the database, which is no deleted one
            assertThat(jdbc.sql("select id from customer where phone = :p").param("p", stored(phone))
                    .query(Long.class).single()).isNotEqualTo(customer);
        });
    }

    /**
     * Runs a test and puts the stock of this thing back as it was: the orders that still wait lapse first, so that what
     * they hold is given back before the stock is set.
     */
    private void keeping(long variant, Runnable test) {
        var before = stock.left(List.of(variant));
        try {
            test.run();
        } finally {
            jdbc.sql("update orders set until = now() - interval '1 second' where status = 'waiting'").update();
            while (orders.lapse() > 0) {
                // until none waits
            }
            before.forEach(stock::set);
        }
    }

    /**
     * A browser of its own: it sends the cookies it was given, keeps those it gets, and drops those it is told to
     * forget. "codes" are those it typed.
     */
    private final class Browser {

        private final Map<String, Cookie> cookies = Collections.synchronizedMap(new LinkedHashMap<>());
        final List<String> codes = new ArrayList<>();

        MvcTestResult send(MockMvcTester.MockMvcRequestBuilder request) {
            for (var cookie : List.copyOf(cookies.values())) {
                request = request.cookie(cookie);
            }
            var answer = request.exchange();
            for (var cookie : answer.getResponse().getCookies()) {
                if (cookie.getMaxAge() == 0) {
                    cookies.remove(cookie.getName());
                } else {
                    cookies.put(cookie.getName(), cookie);
                }
            }
            return answer;
        }

        /** Asks for a sign-in code, reads it from the test inbox and signs in with it. */
        void signIn(String phone) {
            read(post("/api/shop/sign-in/code", Map.of("phone", phone)));
            var code = newest(SIGN_IN_CODE, phone);
            codes.add(code);
            read(post("/api/shop/sign-in", Map.of("phone", phone, "code", code)));
        }

        void put(long variant, int quantity) {
            read(send(mvc.put().uri("/api/shop/cart/" + variant).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("quantity", quantity, "key", UUID.randomUUID())))));
        }

        /** Saves the mug, in its first colour and size, to the wishlist. */
        void wish() {
            var choice = read(mvc.get().uri("/api/shop/products/" + MUG).exchange()).get("choices").get(0);
            read(send(mvc.put().uri("/api/shop/wishlist/" + MUG).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("colour", choice.get("colour").asString(), "size",
                            choice.get("size").asString(), "saved", true, "key", UUID.randomUUID())))));
        }

        /** Orders this many: places the order, and confirms it with the code from the text when it asks for one. */
        String buy(long variant, int quantity, String phone) {
            put(variant, quantity);
            var cart = read(send(mvc.get().uri("/api/shop/cart")));
            var form = new LinkedHashMap<String, Object>(ADDRESS);
            form.put("key", UUID.randomUUID().toString());
            form.put("version", cart.get("version").asInt());
            form.put("total", cart.get("total").get("door").asString());
            form.put("phone", phone);
            var placed = read(post("/api/shop/orders", form));
            var number = placed.get("number").asString();
            if (!placed.get("status").asString().equals("CONFIRMED")) {
                var code = newest(ORDER_CODE, phone);
                codes.add(code);
                var confirmed = read(post("/api/shop/orders/" + number + "/confirm", Map.of("code", code)));
                assertThat(confirmed.get("status").asString()).isEqualTo("CONFIRMED");
            }
            return number;
        }

        JsonNode orders() {
            return read(send(mvc.get().uri("/api/shop/orders")));
        }

        MvcTestResult page(String number) {
            return send(mvc.get().uri("/api/shop/orders/" + number));
        }

        MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }
    }

    private static List<String> numbers(JsonNode orders) {
        return orders.valueStream().map(o -> o.get("number").asString()).toList();
    }

    /** The newest code of this kind in the test inbox of a phone. */
    private String newest(Pattern code, String phone) {
        var texts = read(mvc.get().uri("/api/shop/test-inbox").param("phone", phone).exchange()).get("texts");
        return texts.valueStream().map(text -> code.matcher(text.get("body").asString())).filter(Matcher::matches)
                .findFirst().map(m -> m.group(1))
                .orElseThrow(() -> new AssertionError("No code came to " + phone + "."));
    }

    /** The code with its first digit changed. */
    private static String wrong(String code) {
        return (code.charAt(0) == '1' ? "2" : "1") + code.substring(1);
    }

    /** Whose cart and wishlist the account has. */
    private UUID owner(String phone) {
        return jdbc.sql("select owner from customer where phone = :p").param("p", stored(phone)).query(UUID.class)
                .single();
    }

    /** A number as the shop keeps it: +91 and its ten digits. */
    private static String stored(String phone) {
        return "+91" + phone;
    }

    private long count(String sql, long id) {
        return jdbc.sql(sql).param("x", id).query(Long.class).single();
    }

    /** A number of its own for each shopper: ten digits, from 9. */
    private static String phone() {
        return "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    private static long digits(String number) {
        return Long.parseLong(number.replace("-", ""));
    }

    private long mug() {
        return read(mvc.get().uri("/api/shop/products/" + MUG).exchange()).get("choices").get(0).get("id").asLong();
    }

    /** The answer was a refusal at this field; says its words. */
    private String refused(MvcTestResult answer, String field) {
        assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        var problem = json.readTree(answer.getResponse().getContentAsByteArray());
        assertThat(problem.get("fields").has(field)).as(problem.toString()).isTrue();
        return problem.get("fields").get(field).asString();
    }

    private JsonNode read(MvcTestResult answer) {
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }
}
