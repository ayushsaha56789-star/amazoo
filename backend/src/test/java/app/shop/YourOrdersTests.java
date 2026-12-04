package app.shop;

import static org.assertj.core.api.Assertions.assertThat;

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
import app.shop.stock.Stock;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * "Your orders": the orders a shopper sees, newest first, each just as its own page shows it. A guest sees what this
 * browser ordered. An account sees its orders on every browser it signs in on, and those its number confirmed as a
 * guest: they join it when it signs in, or at once when it has an account already. Nobody sees somebody else's.
 */
@ShopTest
class YourOrdersTests {

    private static final String MUG = "chai-mug-320-ml";
    private static final Pattern ORDER_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your order\\."
            + " It works for 10 minutes\\. Nobody from .+ will ever ask you for it\\.");
    private static final Pattern SIGN_IN_CODE = Pattern.compile("(\\d{6}) is your .+ sign-in code\\."
            + " It works for 10 minutes\\. Nobody from .+ will ever ask you for it\\.");
    private static final Map<String, String> ADDRESS = Map.of("name", "Asha Rao", "house", "Flat 12, Lake View",
            "area", "", "city", "Bengaluru", "state", "Karnataka", "pin", "560001");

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
    void aGuestSeesWhatThisBrowserOrderedNewestFirst() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var guest = new Browser();
            assertThat(guest.orders()).isEmpty();

            var first = guest.buy(mug, 1, phone);
            var second = guest.buy(mug, 2, phone);
            // one that waits for its code is not an order yet
            guest.put(mug, 1);
            read(guest.place(phone));

            var list = guest.orders();
            assertThat(numbers(list)).containsExactly(second, first);
            // each is just as its own page shows it: the same total, the same day, the same things
            assertThat(list.get(0)).isEqualTo(read(guest.page(second)));
            assertThat(list.get(1)).isEqualTo(read(guest.page(first)));
            assertThat(list.get(0).get("total").get("door").asString()).isEqualTo("547.00");
            assertThat(list.get(1).get("total").get("door").asString()).isEqualTo("298.00");
            assertThat(list.get(0).get("status").asString()).isEqualTo("CONFIRMED");
            assertThat(list.get(0).get("lines").get(0).get("quantity").asInt()).isEqualTo(2);

            // another browser sees none of them
            assertThat(new Browser().orders()).isEmpty();
        });
    }

    @Test
    void whatANumberOrderedAsAGuestJoinsItsAccountWhenItSignsIn() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var guest = new Browser();
            var mine = guest.buy(mug, 1, phone);
            // somebody else's order, with another number
            var other = new Browser();
            var theirs = other.buy(mug, 1, phone());

            // as the page after an order offers: signing in with the same number keeps the order in the account
            guest.signIn(phone);
            assertThat(numbers(guest.orders())).containsExactly(mine);
            assertThat(read(guest.page(mine)).get("status").asString()).isEqualTo("CONFIRMED");
            assertThat(guest.page(theirs)).hasStatus(HttpStatus.NOT_FOUND);

            // the account has it on every browser it signs in on
            var laptop = new Browser();
            laptop.signIn(phone);
            assertThat(numbers(laptop.orders())).containsExactly(mine);

            // signed out, the browser is a new guest, with no orders
            guest.signOut();
            assertThat(guest.orders()).isEmpty();
            assertThat(guest.page(mine)).hasStatus(HttpStatus.NOT_FOUND);
        });
    }

    @Test
    void aGuestOrderForTheNumberOfAnAccountIsInTheAccountAtOnce() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var mobile = new Browser();
            mobile.signIn(phone);
            assertThat(mobile.orders()).isEmpty();

            // on a laptop, without signing in
            var laptop = new Browser();
            var number = laptop.buy(mug, 1, phone);
            assertThat(numbers(mobile.orders())).containsExactly(number);
            assertThat(numbers(laptop.orders())).containsExactly(number);

            // one that waits for its code is not there
            laptop.put(mug, 1);
            read(laptop.place(phone));
            assertThat(numbers(mobile.orders())).containsExactly(number);
        });
    }

    @Test
    void aGiftStaysWithTheAccountThatOrderedIt() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var friend = phone();
            var giver = new Browser();
            giver.signIn(phone);
            var friendsMobile = new Browser();
            friendsMobile.signIn(friend);

            // for the friend's number, confirmed with the code the friend passes on
            var gift = giver.buy(mug, 1, friend);
            assertThat(numbers(giver.orders())).containsExactly(gift);
            assertThat(friendsMobile.orders()).isEmpty();

            // nor when the friend signs in again
            var friendsLaptop = new Browser();
            friendsLaptop.signIn(friend);
            assertThat(friendsLaptop.orders()).isEmpty();
            assertThat(friendsLaptop.page(gift)).hasStatus(HttpStatus.NOT_FOUND);
        });
    }

    @Test
    void aGuestsBrowserShowsAnOrderUntil30DaysAfterItEnded() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var guest = new Browser();
            var ended = guest.buy(mug, 1, phone);
            read(guest.post("/api/shop/orders/" + ended + "/cancel", Map.of()));
            var underWay = guest.buy(mug, 1, phone);
            assertThat(numbers(guest.orders())).containsExactly(underWay, ended);

            // a month on, a browser that others may use too no longer shows the one that ended, nor its address
            for (var number : List.of(ended, underWay)) {
                jdbc.sql("update order_status_history set at = at - interval '31 days' "
                        + "where order_id = (select id from orders where number = :n)")
                        .param("n", Orders.number(number).orElseThrow()).update();
            }
            assertThat(numbers(guest.orders())).containsExactly(underWay);
            assertThat(guest.page(ended)).hasStatus(HttpStatus.NOT_FOUND);
            assertThat(read(guest.page(underWay)).get("status").asString()).isEqualTo("CONFIRMED");

            // signed in with the number of the orders, both are there again
            guest.signIn(phone);
            assertThat(numbers(guest.orders())).containsExactlyInAnyOrder(underWay, ended);
            assertThat(read(guest.page(ended)).get("status").asString()).isEqualTo("CANCELLED");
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
     * forget.
     */
    private final class Browser {

        private final Map<String, Cookie> cookies = Collections.synchronizedMap(new LinkedHashMap<>());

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
            read(post("/api/shop/sign-in", Map.of("phone", phone, "code", newest(SIGN_IN_CODE, phone))));
        }

        void signOut() {
            read(post("/api/shop/sign-out", Map.of()));
        }

        void put(long variant, int quantity) {
            read(send(mvc.put().uri("/api/shop/cart/" + variant).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("quantity", quantity, "key", UUID.randomUUID())))));
        }

        /** "Place order" for the cart as it is now, to this number. */
        MvcTestResult place(String phone) {
            var cart = read(send(mvc.get().uri("/api/shop/cart")));
            var form = new LinkedHashMap<String, Object>(ADDRESS);
            form.put("key", UUID.randomUUID().toString());
            form.put("version", cart.get("version").asInt());
            form.put("total", cart.get("total").get("door").asString());
            form.put("phone", phone);
            return post("/api/shop/orders", form);
        }

        /** Orders this many: places the order, and confirms it with the code from the text when it asks for one. */
        String buy(long variant, int quantity, String phone) {
            put(variant, quantity);
            var placed = read(place(phone));
            var number = placed.get("number").asString();
            if (!placed.get("status").asString().equals("CONFIRMED")) {
                var confirmed = read(post("/api/shop/orders/" + number + "/confirm",
                        Map.of("code", newest(ORDER_CODE, phone))));
                assertThat(confirmed.get("status").asString()).isEqualTo("CONFIRMED");
            }
            return number;
        }

        List<JsonNode> orders() {
            return read(send(mvc.get().uri("/api/shop/orders"))).valueStream().toList();
        }

        MvcTestResult page(String number) {
            return send(mvc.get().uri("/api/shop/orders/" + number));
        }

        MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }
    }

    private static List<String> numbers(List<JsonNode> orders) {
        return orders.stream().map(o -> o.get("number").asString()).toList();
    }

    /** The newest code of this kind in the test inbox of a phone. */
    private String newest(Pattern code, String phone) {
        var texts = read(mvc.get().uri("/api/shop/test-inbox").param("phone", phone).exchange()).get("texts");
        return texts.valueStream().map(text -> code.matcher(text.get("body").asString())).filter(Matcher::matches)
                .findFirst().map(m -> m.group(1)).orElseThrow(() -> new AssertionError("No code came to " + phone + "."));
    }

    /** A number of its own for each shopper: ten digits, from 9. */
    private static String phone() {
        return "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    private long mug() {
        return read(mvc.get().uri("/api/shop/products/" + MUG).exchange()).get("choices").get(0).get("id").asLong();
    }

    private JsonNode read(MvcTestResult answer) {
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }
}
