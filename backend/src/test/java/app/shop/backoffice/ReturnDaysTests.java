package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.StreamSupport;

import jakarta.servlet.http.Cookie;

import app.shop.ShopTest;
import app.shop.orders.Orders;
import app.shop.staff.Role;
import app.shop.stock.Stock;

import org.jspecify.annotations.Nullable;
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
 * Each thing of an order has its own days to be sent back: the days the page of its product said when it was bought,
 * also when the product's days change later. A thing with 0 days, or whose days are over, can still come back within 7
 * days of delivery when it arrived damaged, wrong, or different from its photos, and then the reason must say so.
 */
@ShopTest
class ReturnDaysTests {

    private static final String MUG = "chai-mug-320-ml";
    private static final String BOTTLE = "steel-bottle-750-ml";
    private static final String COMES_BACK_WHEN_WRONG =
            " when it arrived damaged, wrong, or different from its photos: please say which.";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH);
    private static final Pattern ORDER_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your order\\..*");
    private static final Pattern SIGN_IN_CODE = Pattern.compile("(\\d{6}) is your .+ sign-in code\\..*");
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
    void aThingKeepsTheDaysItsPageSaidWhenItWasBought() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            days(MUG, 30);
            var shopper = new Browser();
            shopper.add(mug, 1);
            var number = shopper.buy(phone());
            days(MUG, 7);
            deliver(number, 10);

            var page = shopper.read(shopper.page(number));
            var line = line(page, MUG);
            assertThat(line.get("returnDays").asInt()).isEqualTo(30);
            assertThat(line.get("back").asString()).isEqualTo("ANY");
            assertThat(line.get("returnBy").asString()).isEqualTo(today().plusDays(20).toString());
            assertThat(page.get("returnBy").asString()).isEqualTo(today().plusDays(20).toString());
            assertThat(page.get("canReturn").asBoolean()).isTrue();

            // on its 10th day it goes back for any reason, as the page said when it was bought
            var asked = shopper.read(shopper.post(giveBack(number), ask(page, MUG, null)));
            assertThat(asked.get("returning").get("step").asString()).isEqualTo("ASKED");
        });
    }

    @Test
    void aThingThatCannotBeSentBackComesBackOnlyWhenItArrivedWrong() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            days(MUG, 0);
            var shopper = new Browser();
            shopper.add(mug, 1);
            var number = shopper.buy(phone());
            deliver(number, 0);

            var page = shopper.read(shopper.page(number));
            var line = line(page, MUG);
            assertThat(line.get("returnDays").asInt()).isZero();
            assertThat(line.get("back").asString()).isEqualTo("FAULT");
            assertThat(none(line.path("returnBy"))).isTrue();
            assertThat(page.get("returnBy").asString()).isEqualTo(today().plusDays(7).toString());

            assertThat(shopper.refused(giveBack(number), ask(page, MUG, null), "reason"))
                    .isEqualTo("Chai mug, 320 ml can only be sent back" + COMES_BACK_WHEN_WRONG);
            assertThat(shopper.refused(giveBack(number), ask(page, MUG, "MIND"), "reason"))
                    .isEqualTo("Chai mug, 320 ml can only be sent back" + COMES_BACK_WHEN_WRONG);
            assertThat(returns(number)).isZero();

            var asked = shopper.read(shopper.post(giveBack(number), ask(page, MUG, "DAMAGED")));
            assertThat(asked.get("returning").get("step").asString()).isEqualTo("ASKED");
        });
    }

    @Test
    void whenAThingsOwnDaysAreOverItStillComesBackWrongForSevenDays() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            days(MUG, 3);
            var shopper = new Browser();
            shopper.add(mug, 1);
            var number = shopper.buy(phone());
            deliver(number, 5);

            var page = shopper.read(shopper.page(number));
            var line = line(page, MUG);
            assertThat(line.get("back").asString()).isEqualTo("FAULT");
            var ended = today().minusDays(2);
            assertThat(line.get("returnBy").asString()).isEqualTo(ended.toString());

            assertThat(shopper.refused(giveBack(number), ask(page, MUG, null), "reason"))
                    .isEqualTo("The 3 days to send back Chai mug, 320 ml ended on " + day(ended) + ". It can still come back"
                            + COMES_BACK_WHEN_WRONG);
            var asked = shopper.read(shopper.post(giveBack(number), ask(page, MUG, "WRONG")));
            assertThat(asked.get("returning").get("step").asString()).isEqualTo("ASKED");
        });
    }

    @Test
    void eachThingOfAnOrderHasItsOwnDays() {
        long mug = variant(MUG);
        long bottle = variant(BOTTLE);
        keeping(List.of(mug, bottle), () -> {
            days(MUG, 0);
            days(BOTTLE, 30);
            var shopper = new Browser();
            shopper.add(mug, 1);
            shopper.add(bottle, 1);
            var number = shopper.buy(phone());
            deliver(number, 10);

            // the mug's 7 days for a broken one are over; the bottle has 20 days to go
            var page = shopper.read(shopper.page(number));
            assertThat(line(page, MUG).get("back").asString()).isEqualTo("NO");
            assertThat(line(page, BOTTLE).get("back").asString()).isEqualTo("ANY");
            assertThat(line(page, BOTTLE).get("returnBy").asString()).isEqualTo(today().plusDays(20).toString());
            assertThat(page.get("returnBy").asString()).isEqualTo(today().plusDays(20).toString());
            assertThat(page.get("canReturn").asBoolean()).isTrue();

            assertThat(shopper.refused(giveBack(number), ask(page, MUG, "DAMAGED"), "things"))
                    .isEqualTo("The days to send back Chai mug, 320 ml ended on " + day(today().minusDays(3)) + ".");
            assertThat(returns(number)).isZero();

            var asked = shopper.read(shopper.post(giveBack(number), ask(page, BOTTLE, null)));
            assertThat(asked.get("returning").get("step").asString()).isEqualTo("ASKED");
        });
    }

    @Test
    void afterTheLongestDaysNothingGoesBack() {
        long mug = variant(MUG);
        long bottle = variant(BOTTLE);
        keeping(List.of(mug, bottle), () -> {
            days(MUG, 0);
            days(BOTTLE, 10);
            var shopper = new Browser();
            shopper.add(mug, 1);
            shopper.add(bottle, 1);
            var number = shopper.buy(phone());
            deliver(number, 11);

            var page = shopper.read(shopper.page(number));
            assertThat(page.get("canReturn").asBoolean()).isFalse();
            assertThat(page.get("returnBy").asString()).isEqualTo(today().minusDays(1).toString());
            assertThat(line(page, BOTTLE).get("back").asString()).isEqualTo("NO");
            assertThat(shopper.refused(giveBack(number), ask(page, BOTTLE, "DAMAGED"), "step"))
                    .isEqualTo("The days to send things back ended on " + day(today().minusDays(1)) + ".");
            assertThat(returns(number)).isZero();
        });
    }

    /** Packed, handed to the courier, out and delivered, "ago" days ago. */
    private void deliver(String number, int ago) {
        var packer = Admin.owner(mvc, json, jdbc).with(Role.PACKING);
        var path = "/orders/" + number;
        packer.post(path + "/packed", Map.of());
        packer.post(path + "/shipped", Map.of("courier", "Delhivery", "tracking",
                "DL" + ThreadLocalRandom.current().nextInt(10_000_000, 99_999_999)));
        packer.post(path + "/out", Map.of());
        packer.post(path + "/delivered", Map.of());
        if (ago > 0) {
            jdbc.sql("update order_status_history set at = at - make_interval(days => :ago) "
                    + "where order_id = :id and status = 'delivered'").param("ago", ago).param("id", id(number)).update();
        }
    }

    /** The days its product page says a thing may be sent back, from now on. */
    private void days(String slug, int days) {
        assertThat(jdbc.sql("update product set return_days = :days where slug = :slug").param("days", days)
                .param("slug", slug).update()).isOne();
    }

    private static String giveBack(String number) {
        return "/api/shop/orders/" + number + "/return";
    }

    /** One of the things of this product, for this reason or none, and the money to a UPI ID. */
    private static Map<String, Object> ask(JsonNode page, String slug, @Nullable String reason) {
        var ask = new LinkedHashMap<String, Object>();
        ask.put("things", List.of(Map.of("position", position(page, slug), "quantity", 1)));
        if (reason != null) {
            ask.put("reason", reason);
        }
        ask.put("refundTo", "UPI");
        ask.put("upi", "asha.rao@okaxis");
        return ask;
    }

    private static JsonNode line(JsonNode page, String slug) {
        return page.get("lines").get(position(page, slug));
    }

    private static int position(JsonNode page, String slug) {
        var lines = StreamSupport.stream(page.get("lines").spliterator(), false).toList();
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).get("slug").asString().equals(slug)) {
                return i;
            }
        }
        throw new AssertionError("no " + slug + " in " + page);
    }

    private static boolean none(JsonNode node) {
        return node.isMissingNode() || node.isNull();
    }

    private static LocalDate today() {
        return LocalDate.now(INDIA);
    }

    /** A day as the texts and the refusals say it: "Friday 4 December". */
    private static String day(LocalDate day) {
        return DAY.format(day);
    }

    /** The returns of this order that count: not stopped by the shopper. */
    private int returns(String number) {
        return jdbc.sql("select count(*) from return_request where order_id = :id and status <> 'withdrawn'")
                .param("id", id(number)).query(Integer.class).single();
    }

    private long id(String number) {
        return jdbc.sql("select id from orders where number = :n").param("n", Orders.number(number).orElseThrow())
                .query(Long.class).single();
    }

    private List<String> texts(String phone) {
        var answer = mvc.get().uri("/api/shop/test-inbox").param("phone", phone).exchange();
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray()).get("texts").valueStream()
                .map(t -> t.get("body").asString()).toList();
    }

    /** Runs the test, then puts back the stock of these things and the days of their products, and lapses what waits. */
    private void keeping(List<Long> variants, Runnable test) {
        var before = stock.left(variants);
        var kept = jdbc.sql("select slug, return_days from product where slug in (:slugs)").param("slugs", List.of(MUG, BOTTLE))
                .query((rs, n) -> Map.entry(rs.getString(1), rs.getInt(2))).list();
        try {
            test.run();
        } finally {
            kept.forEach(d -> days(d.getKey(), d.getValue()));
            jdbc.sql("update orders set until = now() - interval '1 second' where status = 'waiting'").update();
            while (orders.lapse() > 0) {
                // until none waits
            }
            before.forEach(stock::set);
        }
    }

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

        void add(long variant, int quantity) {
            read(send(mvc.put().uri("/api/shop/cart/" + variant).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("quantity", quantity, "key", UUID.randomUUID())))));
        }

        /**
         * Orders what is in the cart, confirms it with the code when one is asked for, and signs in with the number:
         * only the account of an order sends things back.
         */
        String buy(String phone) {
            var cart = read(send(mvc.get().uri("/api/shop/cart")));
            var form = new LinkedHashMap<String, Object>(ADDRESS);
            form.put("key", UUID.randomUUID().toString());
            form.put("version", cart.get("version").asInt());
            form.put("total", cart.get("total").get("door").asString());
            form.put("phone", phone);
            var placed = read(post("/api/shop/orders", form));
            var number = placed.get("number").asString();
            if (!placed.get("status").asString().equals("CONFIRMED")) {
                var code = texts(phone).stream().map(ORDER_CODE::matcher).filter(Matcher::matches).findFirst()
                        .map(m -> m.group(1)).orElseThrow();
                read(post("/api/shop/orders/" + number + "/confirm", Map.of("code", code)));
            }
            assertThat(post("/api/shop/sign-in/code", Map.of("phone", phone))).hasStatusOk();
            var signIn = texts(phone).stream().map(SIGN_IN_CODE::matcher).filter(Matcher::matches).findFirst()
                    .map(m -> m.group(1)).orElseThrow();
            assertThat(post("/api/shop/sign-in", Map.of("phone", phone, "code", signIn))).hasStatusOk();
            return number;
        }

        MvcTestResult page(String number) {
            return send(mvc.get().uri("/api/shop/orders/" + number));
        }

        MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }

        /** The message of a field that the server refused, after making sure it was refused. */
        String refused(String path, Map<String, ?> body, String field) {
            var answer = post(path, body);
            assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
            var message = read(answer).path("fields").path(field);
            assertThat(message.isMissingNode()).as("a message for %s in %s", field, read(answer)).isFalse();
            return message.asString();
        }

        JsonNode read(MvcTestResult answer) {
            return ReturnDaysTests.this.read(answer);
        }
    }

    private JsonNode read(MvcTestResult answer) {
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private static String phone() {
        return "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    private long variant(String slug) {
        return read(mvc.get().uri("/api/shop/products/" + slug).exchange()).get("choices").get(0).get("id").asLong();
    }
}
